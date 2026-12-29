package com.dati.mcp.domain.service;

import com.dati.TestFixtures;
import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.auth.domain.service.UserService;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.mcp.domain.model.McpChangeAction;
import com.dati.mcp.domain.model.McpChangeObjectType;
import com.dati.mcp.server.pojo.McpServiceChangeVO;
import com.dati.semantic.repository.dao.ConceptDAO;
import com.dati.semantic.repository.dao.ConceptRelationDAO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.TableRelationDAO;
import com.dati.db.execution.QueryExecutionPipeline;
import com.dati.mcp.domain.model.McpCustomTool;
import com.dati.mcp.domain.model.McpDataScopeAccessMode;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpPrebuiltToolConfig;
import com.dati.mcp.domain.model.McpPrompt;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.DataSourcePO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.mcp.domain.model.McpResolvedTable;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.McpServiceStatus;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.ToolConfig;
import com.dati.semantic.domain.model.OntologyGraph;
import com.dati.semantic.domain.service.SubjectPublishGate;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.dao.McpServiceSnapshotDAO;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.mcp.repository.mapper.McpServiceSnapshotMapper;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.mcp.repository.po.McpServiceSnapshotPO;
import com.dati.mcp.server.converter.PromptDefinitionConverter;
import com.dati.mcp.server.converter.ToolDefinitionConverter;
import com.dati.mcp.server.converter.ToolResultConverter;
import com.dati.mcp.server.endpoint.McpClientRegistry;
import com.dati.mcp.server.endpoint.McpEndpointService;
import com.dati.mcp.server.endpoint.McpProtocolHandler;
import com.dati.mcp.server.pojo.McpServiceDiffVO;
import com.dati.mcp.server.pojo.SqlExecution;
import com.dati.mcp.server.pojo.StatementResult;
import com.dati.mcp.server.resolver.SnapshotToolResolver;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.permission.repository.dao.UserDataGrantDAO;
import com.dati.semantic.domain.model.Metric;
import com.dati.semantic.domain.service.AssistantGovernedQuery;
import com.dati.semantic.domain.service.SemanticSearchService;
import com.dati.common.template.HandlebarsStyleParser;
import com.dati.common.template.TextRenderer;
import com.dati.mcp.domain.service.SystemVariableResolver;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class McpServicePublishServiceTest {

    @Mock
    private McpServiceDAO mcpServiceDAO;

    @Mock
    private McpServiceSnapshotDAO snapshotDAO;

    @Mock
    private McpServiceDataScopeService dataScopeService;

    @Mock
    private McpToolService toolService;

    @Mock
    private McpPromptService promptService;

    @Mock
    private PermissionService permissionService;

    @Mock
    private TableInfoDAO tableInfoDAO;

    @Mock
    private SubjectTableDAO subjectTableDAO;

    @Mock
    private com.dati.semantic.domain.service.MetricService metricService;
    @Mock private com.dati.semantic.domain.service.OntologyGraphService ontology;

    @Mock
    private McpTableRelationSnapshotService relationSnapshotService;

    @Mock
    private com.dati.semantic.domain.service.SubjectPublishGate publishGate;
    @Mock
    private org.springframework.context.ApplicationEventPublisher events;
    @Mock private EntityManager persistence;
    @Mock private SubjectDAO subjectDAO;
    @Mock private DataSourceDAO dataSourceDAO;
    @Mock private TableRelationDAO tableRelationDAO;
    @Mock private ConceptDAO conceptDAO;
    @Mock private ConceptRelationDAO conceptRelationDAO;
    @Mock private UserService userService;

    @InjectMocks
    private McpServicePublishService publishService;

    private McpServicePO testServicePO;
    private User actor;
    private User adminActor;

    @Test
    @DisplayName("Diff lists metrics of a deleted subject as deleted rows without per-subject permission checks")
    void diffListsMetricsOfRemovedPublishedSubject() {
        String serviceId = testServicePO.getId();
        testServicePO.setStatus(McpServiceStatus.PUBLISHED);
        testServicePO.setActiveVersionId("active");
        testServicePO.setActiveVersionNumber(1);

        var scope = new McpServiceDataScope();
        scope.setServiceId(serviceId);
        scope.setScopeType(McpDataScopeType.SUBJECT);
        scope.setReferenceId("retired-subject");
        var oldMetric = new McpServiceSnapshot.MetricDraft("old-metric", "retired-subject", "warehouse",
            "retired_quality", "Previous yield", "", List.of(), null, null, null, null, List.of(),
            "SELECT 1", List.of(), 30, 100, 1);
        var active = new McpServiceSnapshot.SnapshotContent();
        var info = new McpServiceSnapshot.ServiceInfo();
        info.setName(testServicePO.getName());
        info.setDescription(testServicePO.getDescription());
        info.setCode(testServicePO.getCode());
        active.setServiceInfo(info);
        active.setDataScopes(List.of(McpServiceSnapshotMapper.toDataScopeDraft(scope)));
        active.setMetrics(List.of(oldMetric));
        var station = new OntologyGraph.Node("retired-subject", "station", "station", "Station",
            null, List.of(), "stations", "id", null);
        active.setOntology(new OntologyGraph(List.of(station), List.of(), List.of()));
        var po = new McpServiceSnapshotPO();
        po.setId("active");
        po.setServiceId(serviceId);
        po.setVersionNumber(1);
        po.setSnapshotContent(JsonUtils.toJson(active));

        when(mcpServiceDAO.findById(serviceId)).thenReturn(Optional.of(testServicePO));
        when(snapshotDAO.findById("active")).thenReturn(Optional.of(po));
        when(dataScopeService.getDataScope(serviceId)).thenReturn(List.of());
        when(toolService.listTools(serviceId)).thenReturn(new ToolsResult(List.of(), List.of()));

        McpServiceDiffVO diff = publishService.getDiff(serviceId);

        verify(permissionService).requireAdmin();
        assertThat(diff.isHasChanges()).isTrue();
        assertThat(diff.getActiveVersionNumber()).isEqualTo(1);
        assertThat(diff.getChanges()).extracting(McpServiceChangeVO::getObjectType)
            .containsExactly(McpChangeObjectType.DATA_SCOPE, McpChangeObjectType.METRIC, McpChangeObjectType.CONCEPT);
        McpServiceChangeVO metric = change(diff, McpChangeObjectType.METRIC, "Previous yield");
        assertThat(metric.getAction()).isEqualTo(McpChangeAction.DELETED);
        assertThat(metric.getBefore()).containsEntry("code", "retired_quality")
            .containsEntry("subject_name", "retired-subject")
            .containsKey("data_source_name")
            .doesNotContainKeys("metric_id", "subject_id", "data_source_id");
        assertThat(metric.getAfter()).isNull();
        assertThat(metric.getModifiedBy()).isNull();
        assertThat(metric.getModifiedAt()).isNull();
        assertThat(change(diff, McpChangeObjectType.DATA_SCOPE, "retired-subject").getAction())
            .isEqualTo(McpChangeAction.DELETED);
        assertThat(change(diff, McpChangeObjectType.CONCEPT, "Station").getAction())
            .isEqualTo(McpChangeAction.DELETED);
    }

    private static McpServiceChangeVO change(McpServiceDiffVO diff, McpChangeObjectType type, String name) {
        return diff.getChanges().stream()
            .filter(change -> change.getObjectType() == type && java.util.Objects.equals(name, change.getObjectName()))
            .findFirst()
            .orElseThrow(() -> new AssertionError("No " + type + " change named " + name + " in " + diff.getChanges()));
    }

    @Test
    void assistantExternalMcpAndPlaygroundUseThePublishedMetricAcrossVersionChanges() {
        String serviceId = testServicePO.getId();
        String subjectId = "quality";
        var scope = new McpServiceDataScope();
        scope.setServiceId(serviceId);
        scope.setScopeType(McpDataScopeType.SUBJECT);
        scope.setReferenceId(subjectId);
        var metric = new Metric();
        metric.setId("fpy");
        metric.setCode("first_pass_yield");
        metric.setSubjectId(subjectId);
        metric.setDataSourceId("warehouse");
        setDraftRevision(metric, 1);
        var configured = List.of(McpToolType.SEARCH_SEMANTICS, McpToolType.INSPECT_METRIC, McpToolType.QUERY_METRIC)
            .stream().map(type -> {
                var config = new McpPrebuiltToolConfig();
                config.setToolType(type);
                config.setEnabled(true);
                config.setConfig(type.getDefaultConfig());
                return config;
            }).toList();
        when(mcpServiceDAO.findById(serviceId)).thenReturn(Optional.of(testServicePO));
        when(mcpServiceDAO.findByCode(testServicePO.getCode())).thenReturn(Optional.of(testServicePO));
        when(dataScopeService.getDataScope(serviceId)).thenReturn(List.of(scope));
        when(subjectTableDAO.findTablesBySubjectId(eq(subjectId), any(Pageable.class))).thenReturn(new PageImpl<>(List.of()));
        when(metricService.getMetricsBySubjectIds(List.of(subjectId))).thenReturn(List.of(metric));
        when(toolService.listTools(serviceId)).thenReturn(new ToolsResult(configured, List.of()));
        when(permissionService.canSubject(subjectId, Permission.VIEW)).thenReturn(true);
        var stored = new HashMap<String, McpServiceSnapshotPO>();
        when(snapshotDAO.findMaxVersionNumberByServiceId(serviceId)).thenAnswer(invocation -> stored.size());
        when(snapshotDAO.save(any(McpServiceSnapshotPO.class))).thenAnswer(invocation -> {
            McpServiceSnapshotPO record = invocation.getArgument(0);
            record.setId("snapshot-" + record.getVersionNumber());
            stored.put(record.getId(), record);
            return record;
        });
        when(snapshotDAO.findById(anyString())).thenAnswer(invocation -> Optional.ofNullable(stored.get(invocation.getArgument(0))));
        when(snapshotDAO.findTop2ByServiceIdAndVersionNumber(serviceId, 1)).thenAnswer(invocation -> List.of(stored.get("snapshot-1")));
        var sql = mock(ParameterizedSqlExecutor.class);
        when(sql.execute(any())).thenAnswer(invocation -> {
            ToolExecutionContext context = invocation.getArgument(0);
            String template = ((ToolConfig.ParamSqlConfig) context.config()).getSqlTemplate();
            int value = Integer.parseInt(template.substring("SELECT ".length()));
            return new SqlExecution(template,
                List.of(StatementResult.select(List.of("fpy"), List.of(List.of(value)), false)), null);
        });
        var dispatcher = new PublishedToolDispatcher(new SnapshotToolResolver(), new ToolParameterBinder(), List.of(
            new SearchSemanticsExecutor(mock(SemanticSearchService.class), tableInfoDAO, mock(ColumnInfoDAO.class)),
            new InspectMetricExecutor(mock(MetricTrendTime.class)), new QueryMetricExecutor(sql, mock(UserDataGrantDAO.class), permissionService,
                mock(MetricTrendTime.class))), permissionService);
        var snapshots = new McpActiveSnapshotCache(snapshotDAO);
        var publisher = new McpServicePublishService(mcpServiceDAO, snapshotDAO, dataScopeService, toolService,
            promptService, permissionService, tableInfoDAO, subjectTableDAO, metricService, relationSnapshotService,
            ontology, publishGate, event -> snapshots.onSnapshotPublished((SnapshotPublishedEvent) event), persistence,
            subjectDAO, dataSourceDAO, tableRelationDAO, conceptDAO, conceptRelationDAO, userService);
        var audit = new com.dati.mcp.audit.McpAuditTrail(null, new com.dati.mcp.audit.LogSpool("target/test-spool"), 30);
        var assistant = new AssistantGovernedQuery(mcpServiceDAO, snapshots, dispatcher, permissionService, audit,
            mock(InAppSqlGuard.class));
        var toolDefinitions = new ToolDefinitionConverter(new McpParameterSchemaGenerator(),
            new QueryExecutionPipeline(500, 2 * 1024 * 1024, 15, 500_000, null, null));
        var instructions = new McpServiceInstructions(mock(DataSourceService.class));
        var protocol = new McpProtocolHandler(toolDefinitions, dispatcher,
            new ToolResultConverter(),
            new PromptDefinitionConverter(new HandlebarsStyleParser(), new TextRenderer(), new SystemVariableResolver()),
            new ToolResultCache(), mock(UserDataGrantDAO.class), audit, instructions);
        var endpoint = new McpEndpointService(mcpServiceDAO, snapshots, protocol, null,
            new McpClientRegistry(), mock(McpPersonalAuthorization.class), dispatcher, "");
        var llm = mock(LlmChatClient.class);
        when(llm.configured()).thenReturn(true);
        var factory = mock(PlaygroundLlmClientFactory.class);
        when(factory.create(null, null)).thenReturn(new PlaygroundLlmClientFactory.Selection(llm, null));
        var playground = new PlaygroundChatService(factory, mcpServiceDAO, snapshots, toolDefinitions, dispatcher,
            permissionService, audit, instructions);
        var station = new OntologyGraph.Node(subjectId, "station", "station", "Station",
            "Production station", List.of(), "stations", "id", null);
        var graph = new OntologyGraph(List.of(station), List.of(),
            List.of(new OntologyGraph.MetricTag(subjectId, "fpy", station.id())));
        when(ontology.buildSnapshot(List.of(subjectId))).thenReturn(graph);

        publisher.publish(serviceId, "First release");
        assertThat(assistant.ontology(serviceId, subjectId::equals)).isEqualTo(graph);
        assertThat(assistant.inspect(serviceId, "fpy").ontology()).isEqualTo(graph);
        var catalogCall = endpoint.handle(endpointCall("""
            {"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"search_semantics","arguments":{}}}
            """));
        RequestContext.setUser(actor);
        var catalogResponse = (McpSchema.JSONRPCResponse) catalogCall.body();
        assertThat(catalogResponse.error()).isNull();
        var catalog = (McpSchema.CallToolResult) catalogResponse.result();
        assertThat(JsonUtils.parseJson(JsonUtils.toJson(catalog.structuredContent()))
            .path("ontology").path("concepts").path(0).path("id").asText()).isEqualTo("station");
        when(ontology.buildSnapshot(List.of(subjectId))).thenReturn(OntologyGraph.EMPTY);
        assertThat(publisher.getDiff(serviceId).getChanges())
            .extracting(McpServiceChangeVO::getObjectType).contains(McpChangeObjectType.CONCEPT);
        assertThat(assistant.ontology(serviceId, subjectId::equals)).isEqualTo(graph);
        assertPlaygroundMetricRevision(playground, llm, serviceId, 1);
        setDraftRevision(metric, 2);
        assertMetricRevision(assistant, endpoint, 1);
        assertPlaygroundMetricRevision(playground, llm, serviceId, 1);
        configured.stream().filter(tool -> tool.getToolType() == McpToolType.SEARCH_SEMANTICS)
            .findFirst().orElseThrow().setEnabled(false);
        publisher.publish(serviceId, "Second release");
        assertMetricRevision(assistant, endpoint, 2);
        assertPlaygroundMetricRevision(playground, llm, serviceId, 2);
        var disabledSearch = endpoint.handle(endpointCall("""
            {"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"search_semantics","arguments":{}}}
            """));
        RequestContext.setUser(actor);
        assertThat(((McpSchema.JSONRPCResponse) disabledSearch.body()).error().message()).contains("Unknown tool: search_semantics");
        publisher.rollback(serviceId, 1, null, null);
        assertThat(testServicePO.getActiveVersionNumber()).isEqualTo(3);
        assertMetricRevision(assistant, endpoint, 1);
        assertPlaygroundMetricRevision(playground, llm, serviceId, 1);

        publisher.disable(serviceId);
        assertThatThrownBy(() -> playground.chat(serviceId, List.of(), "Current yield?"))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.MS_SERVICE_STATUS_INVALID));
        publisher.enable(serviceId);
        assertThat(testServicePO.getActiveVersionNumber()).isEqualTo(3);
        assertPlaygroundMetricRevision(playground, llm, serviceId, 1);

        when(permissionService.canSubject(subjectId, Permission.VIEW)).thenReturn(false);
        assertThat(assistant.ontology(serviceId, subjectId::equals)).isEqualTo(OntologyGraph.EMPTY);
        assertThat(assistant.search(serviceId, "yield", null)).isEmpty();
        assertThatThrownBy(() -> assistant.detail(serviceId, "fpy"))
            .isInstanceOfSatisfying(DatiException.class, error -> assertThat(error.getCode()).isEqualTo(ErrorCode.SM_METRIC_NOT_FOUND));
        assertThatThrownBy(() -> assistant.query(serviceId, Map.of("metric", "fpy"))).isInstanceOf(DatiException.class);
        assertPlaygroundMetricRevision(playground, llm, serviceId, 1);
    }

    private void assertPlaygroundMetricRevision(PlaygroundChatService playground, LlmChatClient llm,
                                                       String serviceId, int expected) {
        var call = new LlmChatClient.ToolCall("query", "query_metric", Map.of("metric", "fpy"));
        when(llm.chatStreaming(anyList(), anyList(), any(), any(), any()))
            .thenReturn(new LlmChatClient.ChatOutcome(null, List.of(call)))
            .thenReturn(new LlmChatClient.ChatOutcome("Fetched yield", List.of()));

        var previous = RequestContext.snapshot();
        RequestContext.setUser(playgroundAdmin());
        PlaygroundChatService.PlaygroundResult result;
        try {
            result = playground.chat(serviceId, List.of(), "Current yield?");
        } finally {
            RequestContext.restore(previous);
        }

        assertThat(result.reply()).isEqualTo("Fetched yield");
        assertThat(result.toolCalls()).singleElement().satisfies(trace -> {
            assertThat(trace.name()).isEqualTo("query_metric");
            assertThat(trace.success()).as(trace.resultPreview()).isTrue();
            var preview = JsonUtils.parseJson(trace.resultPreview());
            assertThat(preview.path("metric").path("revision").asInt()).isEqualTo(expected);
            assertThat(preview.path("execution").path("results").path(0).path("rows").path(0).path(0).asInt())
                .isEqualTo(expected);
        });
    }

    private User playgroundAdmin() {
        return adminActor;
    }

    private static void setDraftRevision(Metric metric, int version) {
        metric.setName("Yield v" + version);
        metric.setSqlTemplate("SELECT " + version);
        metric.setRevision(version);
    }

    /** A published-endpoint call authenticated with the fixture service's access key. */
    private McpEndpointService.McpHttpRequest endpointCall(String body) {
        return new McpEndpointService.McpHttpRequest(testServicePO.getCode(), body,
            "Bearer " + TestFixtures.TEST_MCP_SERVICE_KEY, null, "2025-11-25", "127.0.0.1", "127.0.0.1", null);
    }

    private void assertMetricRevision(AssistantGovernedQuery assistant, McpEndpointService endpoint, int expected) {
        String serviceId = testServicePO.getId();
        assertThat(assistant.search(serviceId, "yield", null)).singleElement()
            .satisfies(metric -> assertThat(metric.revision()).isEqualTo(expected));
        assertThat(assistant.detail(serviceId, "fpy").revision()).isEqualTo(expected);
        assertThat(assistant.inspect(serviceId, "fpy").metric().revision()).isEqualTo(expected);
        var answer = assistant.query(serviceId, Map.of("metric", "fpy")).getFirst();
        assertThat(answer.rows()).containsExactly(List.of(expected));
        assertThat(answer.evidence().revision()).isEqualTo(expected);
        assertThat(answer.evidence().serviceVersion()).isEqualTo(testServicePO.getActiveVersionNumber());

        var previous = RequestContext.snapshot();
        try {
            var rpc = endpoint.handle(endpointCall("""
                {"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"query_metric","arguments":{"metric":"fpy"}}}
                """));
            assertThat(rpc.status().is2xxSuccessful()).isTrue();
            var response = (McpSchema.JSONRPCResponse) rpc.body();
            assertThat(response.error()).isNull();
            var result = (McpSchema.CallToolResult) response.result();
            assertThat(result.isError()).isNotEqualTo(true);
            assertThat(JsonUtils.parseJson(JsonUtils.toJson(result.structuredContent())).path("metric").path("revision").asInt())
                .isEqualTo(expected);
        } finally {
            RequestContext.restore(previous);
        }
    }

    @BeforeEach
    void setUp() {
        testServicePO = TestFixtures.createTestMcpServicePO();
        actor = new User();
        actor.setId(TestFixtures.TEST_USER_ID);
        actor.setName(TestFixtures.TEST_USER_ID);
        RequestContext.setUser(actor);
        adminActor = new User();
        adminActor.setId("admin-tester");
        adminActor.setName("admin-tester");
        adminActor.setRole(UserRole.ADMIN);
        lenient().when(permissionService.isAdmin(adminActor)).thenReturn(true);
        lenient().when(metricService.getMetricsBySubjectIds(any())).thenReturn(List.of());
        lenient().when(publishGate.inspectDraft(anyString()))
            .thenReturn(new com.dati.semantic.domain.service.SubjectPublishGate.Report(List.of(), List.of()));
        lenient().when(relationSnapshotService.buildRelationDrafts(any(), any())).thenReturn(List.of());
        lenient().when(ontology.buildSnapshot(any())).thenReturn(OntologyGraph.EMPTY);
    }

    @AfterEach
    void tearDown() {
        RequestContext.getContext().clear();
    }

    @Test
    @DisplayName("Publish service - creates v1 snapshot and sets status to PUBLISHED")
    void publish_FirstTime_CreatesV1Snapshot() {
        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.of(testServicePO));
        when(snapshotDAO.findMaxVersionNumberByServiceId(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(null);
        when(dataScopeService.getDataScope(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(List.of(TestFixtures.createTestDataScope()));
        when(toolService.listTools(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(new ToolsResult(Collections.emptyList(), Collections.emptyList()));
        when(promptService.listPrompts(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Collections.emptyList());

        when(snapshotDAO.save(any(McpServiceSnapshotPO.class))).thenAnswer(inv -> {
            McpServiceSnapshotPO po = inv.getArgument(0);
            po.setId("snap-001");
            return po;
        });
        when(mcpServiceDAO.save(any(McpServicePO.class))).thenAnswer(inv -> inv.getArgument(0));

        McpServiceSnapshot snapshot = publishService.publish(TestFixtures.TEST_MCP_SERVICE_ID, "Initial Release");

        assertThat(snapshot).isNotNull();
        assertThat(snapshot.getVersionNumber()).isEqualTo(1);
        assertThat(snapshot.getReleaseNote()).isEqualTo("Initial Release");
        assertThat(testServicePO.getStatus()).isEqualTo(McpServiceStatus.PUBLISHED);
        assertThat(testServicePO.getActiveVersionNumber()).isEqualTo(1);
        assertThat(testServicePO.getActiveVersionId()).isEqualTo("snap-001");
    }

    @Test
    @DisplayName("Publish again - version number increments to v2")
    void publish_SecondTime_IncrementsVersionNumber() {
        testServicePO.setStatus(McpServiceStatus.PUBLISHED);
        testServicePO.setActiveVersionNumber(1);
        testServicePO.setActiveVersionId("snap-001");

        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.of(testServicePO));
        when(snapshotDAO.findMaxVersionNumberByServiceId(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(1);
        when(dataScopeService.getDataScope(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(List.of(TestFixtures.createTestDataScope()));
        when(toolService.listTools(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(new ToolsResult(Collections.emptyList(), Collections.emptyList()));
        when(promptService.listPrompts(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Collections.emptyList());

        when(snapshotDAO.save(any(McpServiceSnapshotPO.class))).thenAnswer(inv -> {
            McpServiceSnapshotPO po = inv.getArgument(0);
            po.setId("snap-002");
            return po;
        });
        when(mcpServiceDAO.save(any(McpServicePO.class))).thenAnswer(inv -> inv.getArgument(0));

        String previousVersionId = testServicePO.getActiveVersionId();
        McpServiceSnapshot snapshot = publishService.publish(TestFixtures.TEST_MCP_SERVICE_ID, "Update v2");

        assertThat(snapshot.getVersionNumber()).isEqualTo(2);
        verify(events).publishEvent(argThat((Object event) -> event instanceof SnapshotPublishedEvent published
            && published.serviceId().equals(TestFixtures.TEST_MCP_SERVICE_ID)
            && java.util.Objects.equals(published.previousVersionId(), previousVersionId)
            && published.version() == 2));
        assertThat(testServicePO.getActiveVersionNumber()).isEqualTo(2);
        assertThat(testServicePO.getActiveVersionId()).isEqualTo("snap-002");
    }

    @Test
    @DisplayName("Publish service - blocks publish when validation cases are not passing")
    void publish_ValidationCaseFailing_BlocksPublish() {
        McpServiceDataScope subjectScope = TestFixtures.createTestDataScope();
        subjectScope.setScopeType(McpDataScopeType.SUBJECT);
        subjectScope.setReferenceId("subject-1");
        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.of(testServicePO));
        when(dataScopeService.getDataScope(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(List.of(subjectScope));
        when(publishGate.inspectDraft("subject-1")).thenReturn(new com.dati.semantic.domain.service.SubjectPublishGate.Report(
            List.of(new com.dati.semantic.domain.service.SubjectPublishGate.Issue(
                "VALIDATION_FAILED", "case-1", "FPY regression: latest validation did not pass")), List.of()));

        assertThatThrownBy(() -> publishService.publish(TestFixtures.TEST_MCP_SERVICE_ID, "blocked"))
            .isInstanceOf(DatiException.class)
            .hasMessageContaining("FPY regression")
            .satisfies(error -> assertThat(((DatiException) error).getCode()).isEqualTo(ErrorCode.MS_SERVICE_VALIDATION_FAILED));
    }

    @Test
    @DisplayName("Disable service - status changes from PUBLISHED to DISABLED")
    void disable_ServiceIsPublished_ChangesStatusToDisabled() {
        testServicePO.setStatus(McpServiceStatus.PUBLISHED);
        testServicePO.setActiveVersionNumber(1);
        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.of(testServicePO));
        when(mcpServiceDAO.save(any(McpServicePO.class))).thenAnswer(inv -> inv.getArgument(0));

        publishService.disable(TestFixtures.TEST_MCP_SERVICE_ID);

        assertThat(testServicePO.getStatus()).isEqualTo(McpServiceStatus.DISABLED);
    }

    @Test
    @DisplayName("Enable service - status restores from DISABLED to PUBLISHED")
    void enable_ServiceIsDisabled_RestoresStatusToPublished() {
        testServicePO.setStatus(McpServiceStatus.DISABLED);
        testServicePO.setActiveVersionNumber(1);
        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.of(testServicePO));
        when(mcpServiceDAO.save(any(McpServicePO.class))).thenAnswer(inv -> inv.getArgument(0));

        publishService.enable(TestFixtures.TEST_MCP_SERVICE_ID);

        assertThat(testServicePO.getStatus()).isEqualTo(McpServiceStatus.PUBLISHED);
    }

    @Test
    @DisplayName("Draft never published - getDiff returns hasChanges true")
    void getDiff_DraftNeverPublished_HasChangesIsTrue() {
        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.of(testServicePO));
        when(dataScopeService.getDataScope(TestFixtures.TEST_MCP_SERVICE_ID))
            .thenReturn(List.of(TestFixtures.createTestDataScope()));
        when(toolService.listTools(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(new ToolsResult(List.of(), List.of()));
        when(promptService.listPrompts(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(List.of());

        McpServiceDiffVO diff = publishService.getDiff(TestFixtures.TEST_MCP_SERVICE_ID);

        assertThat(diff.isHasChanges()).isTrue();
        assertThat(diff.getActiveVersionNumber()).isNull();
        assertThat(diff.getChanges()).isNotEmpty();
        assertThat(diff.getChanges()).extracting(McpServiceChangeVO::getAction)
            .containsOnly(McpChangeAction.ADDED);
        assertThat(diff.getChanges()).extracting(McpServiceChangeVO::getObjectType)
            .contains(McpChangeObjectType.BASIC_INFO, McpChangeObjectType.DATA_SCOPE);
    }

    @Test
    @DisplayName("Modified draft - getDiff computes Tools/Prompts/Scope change details")
    void getDiff_DraftModified_CalculatesDiffDetails() {
        testServicePO.setStatus(McpServiceStatus.PUBLISHED);
        testServicePO.setActiveVersionId("snap-001");
        testServicePO.setActiveVersionNumber(1);

        McpServiceSnapshot.SnapshotContent content = new McpServiceSnapshot.SnapshotContent();
        McpServiceSnapshot.ServiceInfo sInfo = new McpServiceSnapshot.ServiceInfo();
        sInfo.setId("mcp-svc-001");
        sInfo.setName("Test MCP Service");
        sInfo.setDescription("Old desc");
        sInfo.setCode("test-mcp-service");
        content.setServiceInfo(sInfo);
        content.setDataScopes(Collections.emptyList());
        content.setPrebuiltTools(Collections.emptyList());
        content.setCustomTools(Collections.emptyList());
        content.setPrompts(Collections.emptyList());

        McpServiceSnapshotPO snapshotPO = new McpServiceSnapshotPO();
        snapshotPO.setId("snap-001");
        snapshotPO.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        snapshotPO.setVersionNumber(1);
        snapshotPO.setSnapshotContent(com.dati.common.JsonUtils.toJson(content));

        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.of(testServicePO));
        when(snapshotDAO.findById("snap-001")).thenReturn(Optional.of(snapshotPO));

        McpCustomTool tool = TestFixtures.createTestCustomTool();
        McpPrompt prompt = TestFixtures.createTestMcpPrompt();
        when(dataScopeService.getDataScope(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(List.of(TestFixtures.createTestDataScope()));
        when(toolService.listTools(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(new ToolsResult(Collections.emptyList(), List.of(tool)));
        when(promptService.listPrompts(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(List.of(prompt));

        McpServiceDiffVO diff = publishService.getDiff(TestFixtures.TEST_MCP_SERVICE_ID);

        assertThat(diff.isHasChanges()).isTrue();
        McpServiceChangeVO toolChange = change(diff, McpChangeObjectType.TOOL, "list_tasks");
        assertThat(toolChange.getAction()).isEqualTo(McpChangeAction.ADDED);
        assertThat(toolChange.getBefore()).isNull();
        assertThat(toolChange.getAfter()).containsEntry("name", "list_tasks");
        McpServiceChangeVO promptChange = change(diff, McpChangeObjectType.PROMPT, "analyze_table");
        assertThat(promptChange.getAction()).isEqualTo(McpChangeAction.ADDED);
        assertThat(promptChange.getBefore()).isNull();
        assertThat(promptChange.getAfter()).containsEntry("name", "analyze_table");
        assertThat(change(diff, McpChangeObjectType.BASIC_INFO, "Test MCP Service").getAction())
            .isEqualTo(McpChangeAction.MODIFIED);
    }

    @Test
    @DisplayName("Service not found - throws MS_SERVICE_NOT_FOUND")
    void publish_NotFound_ThrowsDatiException() {
        when(mcpServiceDAO.findById("non-exist")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> publishService.publish("non-exist", "note"))
                .isInstanceOf(DatiException.class);
    }

    @Test
    @DisplayName("Query snapshots - throws MS_SERVICE_NOT_FOUND when service does not exist")
    void getSnapshots_serviceNotFound_shouldThrow() {
        when(mcpServiceDAO.findById("non-exist")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> publishService.getSnapshots("non-exist"))
                .isInstanceOf(DatiException.class)
                .satisfies(e -> assertThat(((DatiException) e).getCode())
                        .isEqualTo(ErrorCode.MS_SERVICE_NOT_FOUND));
    }

    @Test
    @DisplayName("Publish service - empty data scope rejected (MS019)")
    void publish_EmptyDataScope_Throws() {
        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.of(testServicePO));
        when(dataScopeService.getDataScope(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Collections.emptyList());

        assertThatThrownBy(() -> publishService.publish(TestFixtures.TEST_MCP_SERVICE_ID, "note"))
                .isInstanceOf(DatiException.class)
                .extracting(e -> ((DatiException) e).getCode())
                .isEqualTo(ErrorCode.MS_SERVICE_DATA_SCOPE_EMPTY);
    }

    // ── diff：审计字段差异不应误报变更 ──

    @Test
    @DisplayName("Prebuilt config changed - diff lists the modified prebuilt tool")
    void getDiff_PrebuiltChanged_ReportsModifiedTools() {
        testServicePO.setStatus(McpServiceStatus.PUBLISHED);
        testServicePO.setActiveVersionId("snap-001");
        testServicePO.setActiveVersionNumber(1);

        // 快照：SEARCH_METADATA timeout=30（默认）
        McpServiceSnapshot.SnapshotContent content = new McpServiceSnapshot.SnapshotContent();
        McpServiceSnapshot.ServiceInfo sInfo = new McpServiceSnapshot.ServiceInfo();
        sInfo.setId("mcp-svc-001");
        sInfo.setName("Test MCP Service");
        sInfo.setDescription("Test MCP service for unit tests");
        sInfo.setCode("test-mcp-service");
        content.setServiceInfo(sInfo);
        content.setDataScopes(Collections.emptyList());
        content.setCustomTools(Collections.emptyList());
        content.setPrompts(Collections.emptyList());
        McpPrebuiltToolConfig snapshotPrebuilt = new McpPrebuiltToolConfig();
        snapshotPrebuilt.setId("pre-001");
        snapshotPrebuilt.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        snapshotPrebuilt.setToolType(McpToolType.SEARCH_METADATA);
        snapshotPrebuilt.setEnabled(true);
        snapshotPrebuilt.setConfig(new ToolConfig.SearchMetadataConfig());
        content.setPrebuiltTools(List.of(McpServiceSnapshotMapper.toPrebuiltToolDraft(snapshotPrebuilt)));

        McpServiceSnapshotPO snapshotPO = new McpServiceSnapshotPO();
        snapshotPO.setId("snap-001");
        snapshotPO.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        snapshotPO.setVersionNumber(1);
        snapshotPO.setSnapshotContent(com.dati.common.JsonUtils.toJson(content));

        // 草稿：SEARCH_METADATA timeout=60（真实变更）
        McpPrebuiltToolConfig currentPrebuilt = new McpPrebuiltToolConfig();
        currentPrebuilt.setId("pre-001");
        currentPrebuilt.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        currentPrebuilt.setToolType(McpToolType.SEARCH_METADATA);
        currentPrebuilt.setEnabled(true);
        ToolConfig.SearchMetadataConfig cfg = new ToolConfig.SearchMetadataConfig();
        cfg.setTimeout(60);
        currentPrebuilt.setConfig(cfg);

        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.of(testServicePO));
        when(snapshotDAO.findById("snap-001")).thenReturn(Optional.of(snapshotPO));
        when(dataScopeService.getDataScope(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(List.of(TestFixtures.createTestDataScope()));
        when(toolService.listTools(TestFixtures.TEST_MCP_SERVICE_ID))
                .thenReturn(new ToolsResult(List.of(currentPrebuilt), Collections.emptyList()));
        when(promptService.listPrompts(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Collections.emptyList());

        McpServiceDiffVO diff = publishService.getDiff(TestFixtures.TEST_MCP_SERVICE_ID);

        McpServiceChangeVO tool = change(diff, McpChangeObjectType.TOOL, "search_tables_and_terms");
        assertThat(tool.getAction()).isEqualTo(McpChangeAction.MODIFIED);
        assertThat(tool.getBefore()).containsEntry("enabled", true);
        assertThat(tool.getAfter()).containsEntry("enabled", true);
    }

    @Test
    @DisplayName("Prebuilt only differs in audit fields (no real change) - diff has no changes")
    void getDiff_PrebuiltOnlyAuditFieldsDiffer_NoChanges() {
        testServicePO.setStatus(McpServiceStatus.PUBLISHED);
        testServicePO.setActiveVersionId("snap-001");
        testServicePO.setActiveVersionNumber(1);

        // 快照：SEARCH_METADATA 带 id，但无时间戳（parseContent 反序列化丢弃审计字段）
        McpServiceSnapshot.SnapshotContent content = new McpServiceSnapshot.SnapshotContent();
        McpServiceSnapshot.ServiceInfo sInfo = new McpServiceSnapshot.ServiceInfo();
        sInfo.setId("mcp-svc-001");
        sInfo.setName("Test MCP Service");
        sInfo.setDescription("Test MCP service for unit tests");
        sInfo.setCode("test-mcp-service");
        content.setServiceInfo(sInfo);
        content.setDataScopes(List.of(McpServiceSnapshotMapper.toDataScopeDraft(TestFixtures.createTestDataScope())));
        content.setCustomTools(Collections.emptyList());
        content.setPrompts(Collections.emptyList());
        McpPrebuiltToolConfig prebuilt = new McpPrebuiltToolConfig();
        prebuilt.setId("pre-001");
        prebuilt.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        prebuilt.setToolType(McpToolType.SEARCH_METADATA);
        prebuilt.setEnabled(true);
        prebuilt.setConfig(new ToolConfig.SearchMetadataConfig());
        content.setPrebuiltTools(List.of(McpServiceSnapshotMapper.toPrebuiltToolDraft(prebuilt)));

        McpServiceSnapshotPO snapshotPO = new McpServiceSnapshotPO();
        snapshotPO.setId("snap-001");
        snapshotPO.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        snapshotPO.setVersionNumber(1);
        snapshotPO.setSnapshotContent(com.dati.common.JsonUtils.toJson(content));

        // 草稿：同一条 prebuilt 记录，但带 DB 审计字段（时间戳）
        McpPrebuiltToolConfig currentPrebuilt = new McpPrebuiltToolConfig();
        currentPrebuilt.setId("pre-001");
        currentPrebuilt.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        currentPrebuilt.setToolType(McpToolType.SEARCH_METADATA);
        currentPrebuilt.setEnabled(true);
        currentPrebuilt.setConfig(new ToolConfig.SearchMetadataConfig());
        currentPrebuilt.setCreatedAt(java.time.Instant.now());
        currentPrebuilt.setUpdatedAt(java.time.Instant.now());

        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.of(testServicePO));
        when(snapshotDAO.findById("snap-001")).thenReturn(Optional.of(snapshotPO));
        when(dataScopeService.getDataScope(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(List.of(TestFixtures.createTestDataScope()));
        when(toolService.listTools(TestFixtures.TEST_MCP_SERVICE_ID))
                .thenReturn(new ToolsResult(List.of(currentPrebuilt), Collections.emptyList()));
        when(promptService.listPrompts(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Collections.emptyList());

        McpServiceDiffVO diff = publishService.getDiff(TestFixtures.TEST_MCP_SERVICE_ID);

        assertThat(diff.isHasChanges()).isFalse();
    }

    @Test
    @DisplayName("Custom tool only differs in audit fields (no real change) - diff has no changes")
    void getDiff_CustomToolOnlyAuditFieldsDiffer_NoChanges() {
        testServicePO.setStatus(McpServiceStatus.PUBLISHED);
        testServicePO.setActiveVersionId("snap-001");
        testServicePO.setActiveVersionNumber(1);

        // 快照：custom tool 带 id，无时间戳（parseContent 丢弃审计字段）
        McpServiceSnapshot.SnapshotContent content = new McpServiceSnapshot.SnapshotContent();
        McpServiceSnapshot.ServiceInfo sInfo = new McpServiceSnapshot.ServiceInfo();
        sInfo.setId("mcp-svc-001");
        sInfo.setName("Test MCP Service");
        sInfo.setDescription("Test MCP service for unit tests");
        sInfo.setCode("test-mcp-service");
        content.setServiceInfo(sInfo);
        content.setDataScopes(List.of(McpServiceSnapshotMapper.toDataScopeDraft(TestFixtures.createTestDataScope())));
        content.setPrebuiltTools(Collections.emptyList());
        content.setPrompts(Collections.emptyList());
        McpCustomTool snapshotTool = TestFixtures.createTestCustomTool();
        content.setCustomTools(List.of(McpServiceSnapshotMapper.toCustomToolDraft(snapshotTool)));

        McpServiceSnapshotPO snapshotPO = new McpServiceSnapshotPO();
        snapshotPO.setId("snap-001");
        snapshotPO.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        snapshotPO.setVersionNumber(1);
        snapshotPO.setSnapshotContent(com.dati.common.JsonUtils.toJson(content));

        // 草稿：同 name/config 的 tool，时间戳被回滚刷新
        McpCustomTool currentTool = TestFixtures.createTestCustomTool();
        currentTool.setCreatedAt(java.time.Instant.now());
        currentTool.setUpdatedAt(java.time.Instant.now());

        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.of(testServicePO));
        when(snapshotDAO.findById("snap-001")).thenReturn(Optional.of(snapshotPO));
        when(dataScopeService.getDataScope(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(List.of(TestFixtures.createTestDataScope()));
        when(toolService.listTools(TestFixtures.TEST_MCP_SERVICE_ID))
                .thenReturn(new ToolsResult(Collections.emptyList(), List.of(currentTool)));
        when(promptService.listPrompts(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Collections.emptyList());

        McpServiceDiffVO diff = publishService.getDiff(TestFixtures.TEST_MCP_SERVICE_ID);

        assertThat(diff.isHasChanges()).isFalse();
    }

    @Test
    @DisplayName("Data scope only differs in id/timestamps (no real change) - diff has no changes")
    void getDiff_DataScopeOnlyAuditFieldsDiffer_NoChanges() {
        testServicePO.setStatus(McpServiceStatus.PUBLISHED);
        testServicePO.setActiveVersionId("snap-001");
        testServicePO.setActiveVersionNumber(1);

        McpServiceSnapshot.SnapshotContent content = new McpServiceSnapshot.SnapshotContent();
        McpServiceSnapshot.ServiceInfo sInfo = new McpServiceSnapshot.ServiceInfo();
        sInfo.setId("mcp-svc-001");
        sInfo.setName("Test MCP Service");
        sInfo.setDescription("Test MCP service for unit tests");
        sInfo.setCode("test-mcp-service");
        content.setServiceInfo(sInfo);
        McpServiceDataScope scope = new McpServiceDataScope();
        scope.setId("sc-001");
        scope.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        scope.setScopeType(McpDataScopeType.DATA_SOURCE);
        scope.setReferenceId("ds-001");
        content.setDataScopes(List.of(McpServiceSnapshotMapper.toDataScopeDraft(scope)));
        content.setPrebuiltTools(Collections.emptyList());
        content.setCustomTools(Collections.emptyList());
        content.setPrompts(Collections.emptyList());

        McpServiceSnapshotPO snapshotPO = new McpServiceSnapshotPO();
        snapshotPO.setId("snap-001");
        snapshotPO.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        snapshotPO.setVersionNumber(1);
        snapshotPO.setSnapshotContent(com.dati.common.JsonUtils.toJson(content));

        // 草稿：同一 scope，时间戳被回滚刷新
        McpServiceDataScope currentScope = new McpServiceDataScope();
        currentScope.setId("sc-001");
        currentScope.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        currentScope.setScopeType(McpDataScopeType.DATA_SOURCE);
        currentScope.setReferenceId("ds-001");
        currentScope.setCreatedAt(java.time.Instant.now());
        currentScope.setUpdatedAt(java.time.Instant.now());

        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.of(testServicePO));
        when(snapshotDAO.findById("snap-001")).thenReturn(Optional.of(snapshotPO));
        when(dataScopeService.getDataScope(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(List.of(currentScope));
        when(toolService.listTools(TestFixtures.TEST_MCP_SERVICE_ID))
                .thenReturn(new ToolsResult(Collections.emptyList(), Collections.emptyList()));
        when(promptService.listPrompts(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Collections.emptyList());

        McpServiceDiffVO diff = publishService.getDiff(TestFixtures.TEST_MCP_SERVICE_ID);

        assertThat(diff.isHasChanges()).isFalse();
    }


    @Test
    @DisplayName("Imported table membership change - diff reports DATA_SCOPE")
    void getDiff_ResolvedTablesChanged_ReportsChange() {
        testServicePO.setStatus(McpServiceStatus.PUBLISHED);
        testServicePO.setActiveVersionId("snap-001");
        testServicePO.setActiveVersionNumber(1);

        McpServiceSnapshot.SnapshotContent content = new McpServiceSnapshot.SnapshotContent();
        McpServiceSnapshot.ServiceInfo sInfo = new McpServiceSnapshot.ServiceInfo();
        sInfo.setId(TestFixtures.TEST_MCP_SERVICE_ID);
        sInfo.setName("Test MCP Service");
        sInfo.setDescription("Test MCP service for unit tests");
        sInfo.setCode("test-mcp-service");
        content.setServiceInfo(sInfo);

        McpServiceDataScope activeScope = new McpServiceDataScope();
        activeScope.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        activeScope.setScopeType(McpDataScopeType.DATA_SOURCE);
        activeScope.setReferenceId("ds-001");
        content.setDataScopes(List.of(McpServiceSnapshotMapper.toDataScopeDraft(activeScope)
            .withResolvedTables(List.of(new McpResolvedTable("ds-001", "public", "orders")))));
        content.setPrebuiltTools(Collections.emptyList());
        content.setCustomTools(Collections.emptyList());
        content.setPrompts(Collections.emptyList());

        McpServiceSnapshotPO snapshotPO = new McpServiceSnapshotPO();
        snapshotPO.setId("snap-001");
        snapshotPO.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        snapshotPO.setVersionNumber(1);
        snapshotPO.setSnapshotContent(com.dati.common.JsonUtils.toJson(content));

        McpServiceDataScope currentScope = new McpServiceDataScope();
        currentScope.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        currentScope.setScopeType(McpDataScopeType.DATA_SOURCE);
        currentScope.setReferenceId("ds-001");

        TableInfoPO currentTable = new TableInfoPO();
        currentTable.setDataSourceId("ds-001");
        currentTable.setSchema("public");
        currentTable.setName("customers");

        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.of(testServicePO));
        when(snapshotDAO.findById("snap-001")).thenReturn(Optional.of(snapshotPO));
        when(dataScopeService.getDataScope(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(List.of(currentScope));
        when(tableInfoDAO.findByDataSourceId("ds-001")).thenReturn(List.of(currentTable));
        when(toolService.listTools(TestFixtures.TEST_MCP_SERVICE_ID))
                .thenReturn(new ToolsResult(Collections.emptyList(), Collections.emptyList()));
        when(promptService.listPrompts(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Collections.emptyList());

        McpServiceDiffVO diff = publishService.getDiff(TestFixtures.TEST_MCP_SERVICE_ID);

        McpServiceChangeVO table = change(diff, McpChangeObjectType.DATA_SCOPE, "public.customers");
        assertThat(table.getAction()).isEqualTo(McpChangeAction.ADDED);
        assertThat(table.getBefore()).isNull();
        assertThat(table.getAfter()).containsEntry("schema", "public").containsEntry("table_name", "customers");
        assertThat(table.getModifiedBy()).isNull();
    }

    @Test
    @DisplayName("Data scope access mode change - diff reports DATA_SCOPE")
    void getDiff_DataScopeAccessModeChanged_ReportsChange() {
        testServicePO.setStatus(McpServiceStatus.PUBLISHED);
        testServicePO.setActiveVersionId("snap-001");
        testServicePO.setActiveVersionNumber(1);

        McpServiceSnapshot.SnapshotContent content = new McpServiceSnapshot.SnapshotContent();
        McpServiceSnapshot.ServiceInfo sInfo = new McpServiceSnapshot.ServiceInfo();
        sInfo.setId(TestFixtures.TEST_MCP_SERVICE_ID);
        sInfo.setName("Test MCP Service");
        sInfo.setDescription("Test MCP service for unit tests");
        sInfo.setCode("test-mcp-service");
        content.setServiceInfo(sInfo);

        McpServiceDataScope activeScope = new McpServiceDataScope();
        activeScope.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        activeScope.setScopeType(McpDataScopeType.DATA_SOURCE);
        activeScope.setReferenceId(TestFixtures.TEST_DATASOURCE_ID);
        content.setDataScopes(List.of(McpServiceSnapshotMapper.toDataScopeDraft(activeScope)));
        content.setPrebuiltTools(Collections.emptyList());
        content.setCustomTools(Collections.emptyList());
        content.setPrompts(Collections.emptyList());

        McpServiceSnapshotPO snapshotPO = new McpServiceSnapshotPO();
        snapshotPO.setId("snap-001");
        snapshotPO.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        snapshotPO.setVersionNumber(1);
        snapshotPO.setSnapshotContent(com.dati.common.JsonUtils.toJson(content));

        McpServiceDataScope currentScope = new McpServiceDataScope();
        currentScope.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        currentScope.setScopeType(McpDataScopeType.DATA_SOURCE);
        currentScope.setReferenceId(TestFixtures.TEST_DATASOURCE_ID);
        currentScope.setAccessMode(McpDataScopeAccessMode.SCHEMA_SCOPE);
        currentScope.setAllowedSchemas(List.of("sandbox"));

        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.of(testServicePO));
        when(snapshotDAO.findById("snap-001")).thenReturn(Optional.of(snapshotPO));
        when(dataScopeService.getDataScope(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(List.of(currentScope));
        when(toolService.listTools(TestFixtures.TEST_MCP_SERVICE_ID))
                .thenReturn(new ToolsResult(Collections.emptyList(), Collections.emptyList()));
        when(promptService.listPrompts(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Collections.emptyList());

        McpServiceDiffVO diff = publishService.getDiff(TestFixtures.TEST_MCP_SERVICE_ID);

        McpServiceChangeVO scope = change(diff, McpChangeObjectType.DATA_SCOPE, TestFixtures.TEST_DATASOURCE_ID);
        assertThat(scope.getAction()).isEqualTo(McpChangeAction.MODIFIED);
        assertThat(scope.getBefore()).containsEntry("access_mode", "IMPORTED_TABLES");
        assertThat(scope.getAfter()).containsEntry("access_mode", "SCHEMA_SCOPE").containsEntry("reference_name", TestFixtures.TEST_DATASOURCE_ID);
    }


    @Test
    @DisplayName("Publish subject scope - freezes resolved subject tables into snapshot")
    void publish_SubjectScope_FreezesResolvedTables() {
        McpServiceDataScope scope = new McpServiceDataScope();
        scope.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        scope.setScopeType(McpDataScopeType.SUBJECT);
        scope.setReferenceId("sub-1");

        TableInfoPO table = new TableInfoPO();
        table.setDataSourceId("ds-1");
        table.setSchema("public");
        table.setName("orders");

        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.of(testServicePO));
        when(snapshotDAO.findMaxVersionNumberByServiceId(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(null);
        when(dataScopeService.getDataScope(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(List.of(scope));
        when(subjectTableDAO.findTablesBySubjectId(eq("sub-1"), any(Pageable.class)))
            .thenReturn(new PageImpl<>(List.of(table)));
        when(toolService.listTools(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(new ToolsResult(Collections.emptyList(), Collections.emptyList()));
        when(promptService.listPrompts(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Collections.emptyList());
        when(snapshotDAO.save(any(McpServiceSnapshotPO.class))).thenAnswer(inv -> {
            McpServiceSnapshotPO po = inv.getArgument(0);
            po.setId("snap-001");
            return po;
        });
        when(mcpServiceDAO.save(any(McpServicePO.class))).thenAnswer(inv -> inv.getArgument(0));

        publishService.publish(TestFixtures.TEST_MCP_SERVICE_ID, "freeze scope");

        org.mockito.ArgumentCaptor<McpServiceSnapshotPO> captor = org.mockito.ArgumentCaptor.forClass(McpServiceSnapshotPO.class);
        verify(snapshotDAO).save(captor.capture());
        McpServiceSnapshot.SnapshotContent saved = com.dati.common.JsonUtils.fromJson(
            captor.getValue().getSnapshotContent(), McpServiceSnapshot.SnapshotContent.class);
        assertThat(saved.getDataScopes().getFirst().resolvedTables())
            .containsExactly(new McpResolvedTable("ds-1", "public", "orders"));
    }


    @Test
    @DisplayName("Publish subject scope - freezes subject metrics into snapshot")
    void publish_SubjectScope_FreezesMetrics() {
        McpServiceDataScope scope = new McpServiceDataScope();
        scope.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        scope.setScopeType(McpDataScopeType.SUBJECT);
        scope.setReferenceId("sub-1");

        com.dati.semantic.domain.model.Metric metric = new com.dati.semantic.domain.model.Metric();
        metric.setId("metric-1");
        metric.setSubjectId("sub-1");
        metric.setDataSourceId("ds-1");
        metric.setCode("quality_daily_fpy");
        metric.setName("Quality daily FPY");
        metric.setSqlTemplate("SELECT * FROM quality_daily");
        metric.setTimeout(30);
        metric.setMaxRows(1000);
        metric.setRevision(3);

        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.of(testServicePO));
        when(snapshotDAO.findMaxVersionNumberByServiceId(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(null);
        when(dataScopeService.getDataScope(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(List.of(scope));
        when(subjectTableDAO.findTablesBySubjectId(eq("sub-1"), any(Pageable.class)))
            .thenReturn(new PageImpl<>(List.of()));
        when(metricService.getMetricsBySubjectIds(List.of("sub-1"))).thenReturn(List.of(metric));
        when(toolService.listTools(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(new ToolsResult(Collections.emptyList(), Collections.emptyList()));
        when(promptService.listPrompts(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Collections.emptyList());
        when(snapshotDAO.save(any(McpServiceSnapshotPO.class))).thenAnswer(inv -> {
            McpServiceSnapshotPO po = inv.getArgument(0);
            po.setId("snap-001");
            return po;
        });
        when(mcpServiceDAO.save(any(McpServicePO.class))).thenAnswer(inv -> inv.getArgument(0));

        publishService.publish(TestFixtures.TEST_MCP_SERVICE_ID, "freeze metrics");

        org.mockito.ArgumentCaptor<McpServiceSnapshotPO> captor = org.mockito.ArgumentCaptor.forClass(McpServiceSnapshotPO.class);
        verify(snapshotDAO).save(captor.capture());
        McpServiceSnapshot.SnapshotContent saved = com.dati.common.JsonUtils.fromJson(
            captor.getValue().getSnapshotContent(), McpServiceSnapshot.SnapshotContent.class);
        assertThat(saved.getMetrics()).hasSize(1);
        assertThat(saved.getMetrics().getFirst().code()).isEqualTo("quality_daily_fpy");
        assertThat(saved.getMetrics().getFirst().sqlTemplate()).isEqualTo("SELECT * FROM quality_daily");
        assertThat(saved.getMetrics().getFirst().revision()).isEqualTo(3);
    }

    @Test
    @DisplayName("Publish subject scope - freezes confirmed table relations into snapshot")
    void publish_SubjectScope_FreezesTableRelations() {
        McpServiceDataScope scope = new McpServiceDataScope();
        scope.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        scope.setScopeType(McpDataScopeType.SUBJECT);
        scope.setReferenceId("sub-1");

        com.dati.datasource.repository.po.TableInfoPO fact = new com.dati.datasource.repository.po.TableInfoPO();
        fact.setId("fact-1");
        fact.setDataSourceId("ds-1");
        fact.setSchema("mes");
        fact.setName("t_pass");
        com.dati.datasource.repository.po.TableInfoPO dimension = new com.dati.datasource.repository.po.TableInfoPO();
        dimension.setId("dim-1");
        dimension.setDataSourceId("ds-1");
        dimension.setSchema("mes");
        dimension.setName("t_mo");

        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.of(testServicePO));
        when(snapshotDAO.findMaxVersionNumberByServiceId(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(null);
        when(dataScopeService.getDataScope(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(List.of(scope));
        when(subjectTableDAO.findTablesBySubjectId(eq("sub-1"), any(Pageable.class)))
            .thenReturn(new PageImpl<>(List.of(fact, dimension)));
        McpServiceSnapshot.TableRelationDraft relation = new McpServiceSnapshot.TableRelationDraft(
            "sub-1", "fact-1", "ds-1", "mes", "t_pass", "FMoID",
            "dim-1", "ds-1", "mes", "t_mo", "F_id", "MANY_TO_ONE", "mes-owner", 4);
        when(relationSnapshotService.buildRelationDrafts(eq(List.of("sub-1")), any())).thenReturn(List.of(relation));
        when(toolService.listTools(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(new ToolsResult(Collections.emptyList(), Collections.emptyList()));
        when(promptService.listPrompts(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Collections.emptyList());
        when(snapshotDAO.save(any(McpServiceSnapshotPO.class))).thenAnswer(inv -> {
            McpServiceSnapshotPO po = inv.getArgument(0);
            po.setId("snap-001");
            return po;
        });
        when(mcpServiceDAO.save(any(McpServicePO.class))).thenAnswer(inv -> inv.getArgument(0));

        publishService.publish(TestFixtures.TEST_MCP_SERVICE_ID, "freeze relations");

        org.mockito.ArgumentCaptor<McpServiceSnapshotPO> captor = org.mockito.ArgumentCaptor.forClass(McpServiceSnapshotPO.class);
        verify(snapshotDAO).save(captor.capture());
        McpServiceSnapshot.SnapshotContent saved = com.dati.common.JsonUtils.fromJson(
            captor.getValue().getSnapshotContent(), McpServiceSnapshot.SnapshotContent.class);
        assertThat(saved.getRelations()).hasSize(1);
        McpServiceSnapshot.TableRelationDraft savedRelation = saved.getRelations().getFirst();
        assertThat(savedRelation.factSchema()).isEqualTo("mes");
        assertThat(savedRelation.factTableName()).isEqualTo("t_pass");
        assertThat(savedRelation.factColumn()).isEqualTo("FMoID");
        assertThat(savedRelation.dimensionTableName()).isEqualTo("t_mo");
        assertThat(savedRelation.dimensionColumn()).isEqualTo("F_id");
        assertThat(savedRelation.revision()).isEqualTo(4);
    }

    // ── 回滚 ──

    @Test
    @DisplayName("Rollback - target version content restored to draft and new snapshot created")
    void rollback_OverwritesDraftAndCreatesNewSnapshot() {
        testServicePO.setStatus(McpServiceStatus.PUBLISHED);
        testServicePO.setActiveVersionId("snap-002");
        testServicePO.setActiveVersionNumber(2);

        // v1 快照内容（与当前草稿不同的旧配置）
        McpServiceSnapshot.SnapshotContent v1Content = new McpServiceSnapshot.SnapshotContent();
        McpServiceSnapshot.ServiceInfo v1Info = new McpServiceSnapshot.ServiceInfo();
        v1Info.setId(TestFixtures.TEST_MCP_SERVICE_ID);
        v1Info.setName("Test MCP Service");
        v1Info.setDescription("Legacy description from v1");
        v1Info.setCode("test-mcp-service");
        v1Content.setServiceInfo(v1Info);

        McpServiceDataScope scope = new McpServiceDataScope();
        scope.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        scope.setScopeType(McpDataScopeType.DATA_SOURCE);
        scope.setReferenceId("ds-001");
        v1Content.setDataScopes(List.of(McpServiceSnapshotMapper.toDataScopeDraft(scope)
            .withResolvedTables(List.of(new McpResolvedTable("ds-001", "public", "frozen_orders")))));

        v1Content.setPrebuiltTools(Collections.emptyList());
        McpCustomTool v1Tool = TestFixtures.createTestCustomTool();
        v1Tool.setDescription("v1 tool description");
        v1Content.setCustomTools(List.of(McpServiceSnapshotMapper.toCustomToolDraft(v1Tool)));

        McpPrompt v1Prompt = TestFixtures.createTestMcpPrompt();
        v1Prompt.setDescription("v1 prompt description");
        v1Content.setPrompts(List.of(McpServiceSnapshotMapper.toPromptDraft(v1Prompt)));

        McpServiceSnapshotPO v1SnapshotPO = new McpServiceSnapshotPO();
        v1SnapshotPO.setId("snap-001");
        v1SnapshotPO.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        v1SnapshotPO.setVersionNumber(1);
        v1SnapshotPO.setSnapshotContent(com.dati.common.JsonUtils.toJson(v1Content));

        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.of(testServicePO));
        when(snapshotDAO.findTop2ByServiceIdAndVersionNumber(TestFixtures.TEST_MCP_SERVICE_ID, 1)).thenReturn(List.of(v1SnapshotPO));
        when(snapshotDAO.findMaxVersionNumberByServiceId(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(2);
        when(snapshotDAO.save(any(McpServiceSnapshotPO.class))).thenAnswer(inv -> {
            McpServiceSnapshotPO po = inv.getArgument(0);
            po.setId("snap-003");
            return po;
        });
        when(mcpServiceDAO.save(any(McpServicePO.class))).thenAnswer(inv -> inv.getArgument(0));

        String previousVersionId = testServicePO.getActiveVersionId();
        McpServiceSnapshot snapshot = publishService.rollback(TestFixtures.TEST_MCP_SERVICE_ID, 1, null, "恢复");
        verify(events).publishEvent(argThat((Object event) -> event instanceof SnapshotPublishedEvent published
            && published.serviceId().equals(TestFixtures.TEST_MCP_SERVICE_ID)
            && java.util.Objects.equals(published.previousVersionId(), previousVersionId)
            && published.version() == 3));

        // 1. 草稿被 v1 内容覆盖（基础信息）
        assertThat(testServicePO.getDescription()).isEqualTo("Legacy description from v1");
        // 2. 各组件全量写回草稿
        verify(dataScopeService).saveDataScope(eq(TestFixtures.TEST_MCP_SERVICE_ID), anyList());
        verify(toolService).replaceCustomTools(eq(TestFixtures.TEST_MCP_SERVICE_ID), anyList());
        verify(promptService).replacePrompts(eq(TestFixtures.TEST_MCP_SERVICE_ID), anyList());
        // 3. 生成新快照 v3
        assertThat(snapshot.getVersionNumber()).isEqualTo(3);
        assertThat(snapshot.getReleaseNote()).isEqualTo("Rollback to v1: 恢复");
        assertThat(testServicePO.getActiveVersionNumber()).isEqualTo(3);
        assertThat(testServicePO.getActiveVersionId()).isEqualTo("snap-003");
        assertThat(testServicePO.getStatus()).isEqualTo(McpServiceStatus.PUBLISHED);
        assertThat(snapshot.getContent().getDataScopes().getFirst().resolvedTables())
            .containsExactly(new McpResolvedTable("ds-001", "public", "frozen_orders"));
    }

    @Test
    @DisplayName("Rollback to legacy snapshot with empty data scope - succeeds (MS019 not applied internally)")
    void rollback_ToEmptyDataScopeSnapshot_Succeeds() {
        testServicePO.setStatus(McpServiceStatus.PUBLISHED);
        testServicePO.setActiveVersionId("snap-002");
        testServicePO.setActiveVersionNumber(2);

        // v1 快照：空数据范围（MS018 规则前的历史快照）
        McpServiceSnapshot.SnapshotContent v1Content = new McpServiceSnapshot.SnapshotContent();
        McpServiceSnapshot.ServiceInfo v1Info = new McpServiceSnapshot.ServiceInfo();
        v1Info.setId(TestFixtures.TEST_MCP_SERVICE_ID);
        v1Info.setName("Test MCP Service");
        v1Info.setDescription("Legacy v1");
        v1Info.setCode("test-mcp-service");
        v1Content.setServiceInfo(v1Info);
        v1Content.setDataScopes(Collections.emptyList());
        v1Content.setPrebuiltTools(Collections.emptyList());
        v1Content.setCustomTools(Collections.emptyList());
        v1Content.setPrompts(Collections.emptyList());

        McpServiceSnapshotPO v1SnapshotPO = new McpServiceSnapshotPO();
        v1SnapshotPO.setId("snap-001");
        v1SnapshotPO.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        v1SnapshotPO.setVersionNumber(1);
        v1SnapshotPO.setSnapshotContent(com.dati.common.JsonUtils.toJson(v1Content));

        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.of(testServicePO));
        when(snapshotDAO.findTop2ByServiceIdAndVersionNumber(TestFixtures.TEST_MCP_SERVICE_ID, 1)).thenReturn(List.of(v1SnapshotPO));
        when(snapshotDAO.findMaxVersionNumberByServiceId(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(2);
        when(snapshotDAO.save(any(McpServiceSnapshotPO.class))).thenAnswer(inv -> {
            McpServiceSnapshotPO po = inv.getArgument(0);
            po.setId("snap-003");
            return po;
        });
        when(mcpServiceDAO.save(any(McpServicePO.class))).thenAnswer(inv -> inv.getArgument(0));

        McpServiceSnapshot snapshot = publishService.rollback(TestFixtures.TEST_MCP_SERVICE_ID, 1, null, null);

        assertThat(snapshot.getVersionNumber()).isEqualTo(3);
        assertThat(snapshot.getReleaseNote()).isEqualTo("Rollback to v1");
        assertThat(testServicePO.getActiveVersionNumber()).isEqualTo(3);
    }

    @Test
    @DisplayName("Rollback to missing version - throws")
    void rollback_TargetVersionNotFound_Throws() {
        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.of(testServicePO));
        when(snapshotDAO.findTop2ByServiceIdAndVersionNumber(TestFixtures.TEST_MCP_SERVICE_ID, 99)).thenReturn(List.of());

        assertThatThrownBy(() -> publishService.rollback(TestFixtures.TEST_MCP_SERVICE_ID, 99, null, null))
                .isInstanceOf(DatiException.class)
                .satisfies(e -> assertThat(((DatiException) e).getCode())
                        .isEqualTo(ErrorCode.MS_SERVICE_VERSION_NOT_FOUND));
    }

    // ── 状态机前置条件 ──

    @Test
    @DisplayName("Enable DRAFT service - throws invalid status")
    void enable_DraftService_Throws() {
        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.of(testServicePO));

        assertThatThrownBy(() -> publishService.enable(TestFixtures.TEST_MCP_SERVICE_ID))
                .isInstanceOf(DatiException.class);
    }

    @Test
    @DisplayName("Disable DRAFT service - throws invalid status")
    void disable_DraftService_Throws() {
        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.of(testServicePO));

        assertThatThrownBy(() -> publishService.disable(TestFixtures.TEST_MCP_SERVICE_ID))
                .isInstanceOf(DatiException.class);
    }

    @Test
    @DisplayName("Publish while disabled - status stays DISABLED, only snapshot updated")
    void publish_DisabledService_KeepsStatusDisabled() {
        testServicePO.setStatus(McpServiceStatus.DISABLED);
        testServicePO.setActiveVersionId("snap-001");
        testServicePO.setActiveVersionNumber(1);

        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.of(testServicePO));
        when(snapshotDAO.findMaxVersionNumberByServiceId(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(1);
        when(dataScopeService.getDataScope(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(List.of(TestFixtures.createTestDataScope()));
        when(toolService.listTools(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(new ToolsResult(Collections.emptyList(), Collections.emptyList()));
        when(promptService.listPrompts(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Collections.emptyList());
        when(snapshotDAO.save(any(McpServiceSnapshotPO.class))).thenAnswer(inv -> {
            McpServiceSnapshotPO po = inv.getArgument(0);
            po.setId("snap-002");
            return po;
        });
        when(mcpServiceDAO.save(any(McpServicePO.class))).thenAnswer(inv -> inv.getArgument(0));

        McpServiceSnapshot snapshot = publishService.publish(TestFixtures.TEST_MCP_SERVICE_ID, "update while disabled");

        assertThat(snapshot.getVersionNumber()).isEqualTo(2);
        assertThat(testServicePO.getStatus()).isEqualTo(McpServiceStatus.DISABLED);
        assertThat(testServicePO.getActiveVersionNumber()).isEqualTo(2);
    }

    @Test
    @DisplayName("Publish service - denies without EDIT permission")
    void publish_requiresServiceEdit() {
        McpServicePO other = TestFixtures.createTestMcpServicePO();
        other.setCreatedBy("other-user");
        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.of(other));
        org.mockito.Mockito.doThrow(new DatiException(ErrorCode.PERMISSION_DENIED))
                .when(permissionService).requireMcpService(other, Permission.EDIT);

        DatiException ex = org.junit.jupiter.api.Assertions.assertThrows(DatiException.class,
                () -> publishService.publish(TestFixtures.TEST_MCP_SERVICE_ID, "note"));
        assertThat(ex.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED);
    }

    @Test
    @DisplayName("Diff rejects non-administrators before loading the service")
    void getDiff_requiresAdmin() {
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED)).when(permissionService).requireAdmin();

        DatiException ex = org.junit.jupiter.api.Assertions.assertThrows(DatiException.class,
                () -> publishService.getDiff(TestFixtures.TEST_MCP_SERVICE_ID));

        assertThat(ex.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED);
        verifyNoInteractions(mcpServiceDAO, snapshotDAO, dataScopeService);
    }

    @Test
    @DisplayName("Preview publish - rejects non-administrators before loading the service")
    void previewPublish_requiresAdmin() {
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED)).when(permissionService).requireAdmin();

        DatiException ex = org.junit.jupiter.api.Assertions.assertThrows(DatiException.class,
                () -> publishService.previewPublish(TestFixtures.TEST_MCP_SERVICE_ID));

        assertThat(ex.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED);
        verifyNoInteractions(mcpServiceDAO, dataScopeService, publishGate);
    }

    @Test
    @DisplayName("Preview publish - administrators receive the draft preview")
    void previewPublish_admitsAdministrators() {
        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.of(testServicePO));
        when(dataScopeService.getDataScope(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(List.of());
        when(toolService.listTools(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(new ToolsResult(List.of(), List.of()));
        when(promptService.listPrompts(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(List.of());

        var preview = publishService.previewPublish(TestFixtures.TEST_MCP_SERVICE_ID);

        verify(permissionService).requireAdmin();
        assertThat(preview.blockers()).extracting(SubjectPublishGate.Issue::code).containsExactly("SCOPE_EMPTY");
        assertThat(preview.draftVersion()).isNotBlank();
    }

    @Test
    @DisplayName("Publish service - rejects scope without permission (propagation)")
    void publish_rejectsScopeWithoutPermission() {
        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.of(testServicePO));
        when(dataScopeService.getDataScope(TestFixtures.TEST_MCP_SERVICE_ID))
                .thenReturn(List.of(TestFixtures.createTestDataScope()));
        org.mockito.Mockito.doThrow(new DatiException(ErrorCode.PERMISSION_DENIED))
                .when(dataScopeService).validateScopePermission(anyList());

        DatiException ex = org.junit.jupiter.api.Assertions.assertThrows(DatiException.class,
                () -> publishService.publish(TestFixtures.TEST_MCP_SERVICE_ID, "note"));
        assertThat(ex.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED);
    }

    @Test
    @DisplayName("First release snapshot records the initial summary and the publisher")
    void publish_FirstRelease_RecordsInitialSummaryAndPublisher() {
        String serviceId = TestFixtures.TEST_MCP_SERVICE_ID;
        when(mcpServiceDAO.findById(serviceId)).thenReturn(Optional.of(testServicePO));
        when(snapshotDAO.findMaxVersionNumberByServiceId(serviceId)).thenReturn(null);
        when(dataScopeService.getDataScope(serviceId)).thenReturn(List.of(TestFixtures.createTestDataScope()));
        when(toolService.listTools(serviceId)).thenReturn(new ToolsResult(List.of(), List.of()));
        when(promptService.listPrompts(serviceId)).thenReturn(List.of());
        when(snapshotDAO.save(any(McpServiceSnapshotPO.class))).thenAnswer(invocation -> {
            McpServiceSnapshotPO po = invocation.getArgument(0);
            po.setId("snap-001");
            return po;
        });
        when(mcpServiceDAO.save(any(McpServicePO.class))).thenAnswer(invocation -> invocation.getArgument(0));

        McpServiceSnapshot snapshot = publishService.publish(serviceId, "Initial");

        assertThat(snapshot.getChangeSummary().firstRelease()).isTrue();
        assertThat(snapshot.getChangeSummary().items()).isEmpty();
        assertThat(snapshot.getCreatedBy()).isEqualTo(TestFixtures.TEST_USER_ID);
        assertThat(snapshot.getUpdatedBy()).isEqualTo(TestFixtures.TEST_USER_ID);
    }

    @Test
    @DisplayName("Second release snapshot summarizes changes against the active version")
    void publish_SecondRelease_SummarizesChangesAgainstActiveVersion() {
        String serviceId = TestFixtures.TEST_MCP_SERVICE_ID;
        testServicePO.setStatus(McpServiceStatus.PUBLISHED);
        testServicePO.setActiveVersionId("snap-001");
        testServicePO.setActiveVersionNumber(1);

        var oldInfo = new McpServiceSnapshot.ServiceInfo();
        oldInfo.setId(serviceId);
        oldInfo.setName("Old name");
        oldInfo.setDescription(testServicePO.getDescription());
        oldInfo.setCode(testServicePO.getCode());
        McpPrebuiltToolConfig oldTool = new McpPrebuiltToolConfig();
        oldTool.setServiceId(serviceId);
        oldTool.setToolType(McpToolType.SEARCH_METADATA);
        oldTool.setEnabled(true);
        oldTool.setConfig(new ToolConfig.SearchMetadataConfig());
        var active = new McpServiceSnapshot.SnapshotContent();
        active.setServiceInfo(oldInfo);
        active.setDataScopes(List.of(McpServiceSnapshotMapper.toDataScopeDraft(TestFixtures.createTestDataScope())));
        active.setPrebuiltTools(List.of(McpServiceSnapshotMapper.toPrebuiltToolDraft(oldTool)));
        active.setCustomTools(List.of());
        active.setPrompts(List.of());
        active.setMetrics(List.of());
        active.setRelations(List.of());
        var activePO = new McpServiceSnapshotPO();
        activePO.setId("snap-001");
        activePO.setServiceId(serviceId);
        activePO.setVersionNumber(1);
        activePO.setSnapshotContent(JsonUtils.toJson(active));

        McpPrebuiltToolConfig currentTool = new McpPrebuiltToolConfig();
        currentTool.setServiceId(serviceId);
        currentTool.setToolType(McpToolType.SEARCH_METADATA);
        currentTool.setEnabled(false);
        currentTool.setConfig(new ToolConfig.SearchMetadataConfig());

        when(mcpServiceDAO.findById(serviceId)).thenReturn(Optional.of(testServicePO));
        when(snapshotDAO.findById("snap-001")).thenReturn(Optional.of(activePO));
        when(snapshotDAO.findMaxVersionNumberByServiceId(serviceId)).thenReturn(1);
        when(snapshotDAO.save(any(McpServiceSnapshotPO.class))).thenAnswer(invocation -> {
            McpServiceSnapshotPO po = invocation.getArgument(0);
            po.setId("snap-002");
            return po;
        });
        when(mcpServiceDAO.save(any(McpServicePO.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(dataScopeService.getDataScope(serviceId)).thenReturn(List.of(TestFixtures.createTestDataScope()));
        when(toolService.listTools(serviceId)).thenReturn(new ToolsResult(List.of(currentTool), List.of()));
        when(promptService.listPrompts(serviceId)).thenReturn(List.of());

        McpServiceSnapshot snapshot = publishService.publish(serviceId, "Second");

        assertThat(snapshot.getChangeSummary().firstRelease()).isFalse();
        assertThat(snapshot.getChangeSummary().items()).containsExactly(
            new com.dati.mcp.domain.model.McpServiceReleaseSummary.Item(McpChangeObjectType.BASIC_INFO,
                McpChangeAction.MODIFIED, 1),
            new com.dati.mcp.domain.model.McpServiceReleaseSummary.Item(McpChangeObjectType.TOOL,
                McpChangeAction.MODIFIED, 1));
    }

    @Test
    @DisplayName("Rollback snapshot summarizes what the restored version changes from the active version")
    void rollback_SummarizesChangesAgainstActiveVersion() {
        String serviceId = TestFixtures.TEST_MCP_SERVICE_ID;
        testServicePO.setStatus(McpServiceStatus.PUBLISHED);
        testServicePO.setActiveVersionId("snap-002");
        testServicePO.setActiveVersionNumber(2);

        McpPrebuiltToolConfig v1Tool = new McpPrebuiltToolConfig();
        v1Tool.setServiceId(serviceId);
        v1Tool.setToolType(McpToolType.SEARCH_METADATA);
        v1Tool.setEnabled(true);
        v1Tool.setConfig(new ToolConfig.SearchMetadataConfig());
        var v1Content = new McpServiceSnapshot.SnapshotContent();
        var v1Info = new McpServiceSnapshot.ServiceInfo();
        v1Info.setId(serviceId);
        v1Info.setName("V1 name");
        v1Info.setDescription(testServicePO.getDescription());
        v1Info.setCode(testServicePO.getCode());
        v1Content.setServiceInfo(v1Info);
        v1Content.setDataScopes(List.of());
        v1Content.setPrebuiltTools(List.of(McpServiceSnapshotMapper.toPrebuiltToolDraft(v1Tool)));
        v1Content.setCustomTools(List.of());
        v1Content.setPrompts(List.of());
        v1Content.setMetrics(List.of());
        v1Content.setRelations(List.of());
        v1Content.setOntology(OntologyGraph.EMPTY);

        McpPrebuiltToolConfig v2Tool = new McpPrebuiltToolConfig();
        v2Tool.setServiceId(serviceId);
        v2Tool.setToolType(McpToolType.SEARCH_METADATA);
        v2Tool.setEnabled(false);
        v2Tool.setConfig(new ToolConfig.SearchMetadataConfig());
        var v2Content = new McpServiceSnapshot.SnapshotContent();
        var v2Info = new McpServiceSnapshot.ServiceInfo();
        v2Info.setId(serviceId);
        v2Info.setName("V2 name");
        v2Info.setDescription(testServicePO.getDescription());
        v2Info.setCode(testServicePO.getCode());
        v2Content.setServiceInfo(v2Info);
        v2Content.setDataScopes(List.of());
        v2Content.setPrebuiltTools(List.of(McpServiceSnapshotMapper.toPrebuiltToolDraft(v2Tool)));
        v2Content.setCustomTools(List.of());
        v2Content.setPrompts(List.of());
        v2Content.setMetrics(List.of());
        v2Content.setRelations(List.of());
        v2Content.setOntology(OntologyGraph.EMPTY);

        var v1PO = new McpServiceSnapshotPO();
        v1PO.setId("snap-001");
        v1PO.setServiceId(serviceId);
        v1PO.setVersionNumber(1);
        v1PO.setSnapshotContent(JsonUtils.toJson(v1Content));
        var v2PO = new McpServiceSnapshotPO();
        v2PO.setId("snap-002");
        v2PO.setServiceId(serviceId);
        v2PO.setVersionNumber(2);
        v2PO.setSnapshotContent(JsonUtils.toJson(v2Content));

        when(mcpServiceDAO.findById(serviceId)).thenReturn(Optional.of(testServicePO));
        when(snapshotDAO.findTop2ByServiceIdAndVersionNumber(serviceId, 1)).thenReturn(List.of(v1PO));
        when(snapshotDAO.findById("snap-002")).thenReturn(Optional.of(v2PO));
        when(snapshotDAO.findMaxVersionNumberByServiceId(serviceId)).thenReturn(2);
        when(snapshotDAO.save(any(McpServiceSnapshotPO.class))).thenAnswer(invocation -> {
            McpServiceSnapshotPO po = invocation.getArgument(0);
            po.setId("snap-003");
            return po;
        });
        when(mcpServiceDAO.save(any(McpServicePO.class))).thenAnswer(invocation -> invocation.getArgument(0));

        McpServiceSnapshot snapshot = publishService.rollback(serviceId, 1, null, "恢复");

        assertThat(snapshot.getChangeSummary().firstRelease()).isFalse();
        assertThat(snapshot.getChangeSummary().items()).containsExactly(
            new com.dati.mcp.domain.model.McpServiceReleaseSummary.Item(McpChangeObjectType.BASIC_INFO,
                McpChangeAction.MODIFIED, 1),
            new com.dati.mcp.domain.model.McpServiceReleaseSummary.Item(McpChangeObjectType.TOOL,
                McpChangeAction.MODIFIED, 1));
        assertThat(snapshot.getCreatedBy()).isEqualTo(TestFixtures.TEST_USER_ID);
        verify(toolService).updatePrebuiltTool(eq(serviceId), eq(McpToolType.SEARCH_METADATA), any(), eq(true));
    }

    @Test
    @DisplayName("Preview warns when a permission-dimension metric ships with an enabled SQL tool")
    void previewPublish_WarnsAboutPermissionDimensionSqlBypass() {
        String serviceId = TestFixtures.TEST_MCP_SERVICE_ID;
        var scope = new McpServiceDataScope();
        scope.setServiceId(serviceId);
        scope.setScopeType(McpDataScopeType.SUBJECT);
        scope.setReferenceId("quality");
        var metric = new Metric();
        metric.setId("m1");
        metric.setCode("fpy");
        metric.setName("FPY");
        metric.setSubjectId("quality");
        metric.setDataSourceId("ds-1");
        metric.setMeasureExpression("SUM(pass)");
        metric.setPermissionDimension("plant");
        var sqlTool = new McpPrebuiltToolConfig();
        sqlTool.setServiceId(serviceId);
        sqlTool.setToolType(McpToolType.EXECUTE_SQL);
        sqlTool.setEnabled(true);
        sqlTool.setConfig(new ToolConfig.ExecuteSqlConfig());

        when(mcpServiceDAO.findById(serviceId)).thenReturn(Optional.of(testServicePO));
        when(dataScopeService.getDataScope(serviceId)).thenReturn(List.of(scope));
        when(toolService.listTools(serviceId)).thenReturn(new ToolsResult(List.of(sqlTool), List.of()));
        when(promptService.listPrompts(serviceId)).thenReturn(List.of());
        when(metricService.getMetricsBySubjectIds(List.of("quality"))).thenReturn(List.of(metric));
        when(subjectTableDAO.findTablesBySubjectId(eq("quality"), any(Pageable.class)))
            .thenReturn(new PageImpl<>(List.of()));

        var preview = publishService.previewPublish(serviceId);

        assertThat(preview.warnings()).anySatisfy(warning -> {
            assertThat(warning.code()).isEqualTo("PERMISSION_DIMENSION_SQL_BYPASS");
            assertThat(warning.message()).contains("execute_sql");
        });

        metric.setPermissionDimension(null);
        var unrestricted = publishService.previewPublish(serviceId);
        assertThat(unrestricted.warnings()).extracting(SubjectPublishGate.Issue::code)
            .doesNotContain("PERMISSION_DIMENSION_SQL_BYPASS");
    }

    @Test
    @DisplayName("Added table inside an existing subject scope takes its operator from subject_table")
    void diff_AddedTableUnderSubjectScope_UsesSubjectTableAudit() {
        String serviceId = TestFixtures.TEST_MCP_SERVICE_ID;
        testServicePO.setStatus(McpServiceStatus.PUBLISHED);
        testServicePO.setActiveVersionId("active");
        testServicePO.setActiveVersionNumber(1);

        var orders = new TableInfoPO();
        orders.setId("t-orders");
        orders.setDataSourceId("ds-1");
        orders.setSchema("public");
        orders.setName("orders");
        var customers = new TableInfoPO();
        customers.setId("t-customers");
        customers.setDataSourceId("ds-1");
        customers.setSchema("public");
        customers.setName("customers");

        var activeInfo = new McpServiceSnapshot.ServiceInfo();
        activeInfo.setId(serviceId);
        activeInfo.setName(testServicePO.getName());
        activeInfo.setDescription(testServicePO.getDescription());
        activeInfo.setCode(testServicePO.getCode());
        var activeScope = new McpServiceSnapshot.DataScopeDraft(serviceId, McpDataScopeType.SUBJECT, "sub-1",
            McpDataScopeAccessMode.IMPORTED_TABLES, List.of(), List.of(new McpResolvedTable("ds-1", "public", "orders")));
        var active = new McpServiceSnapshot.SnapshotContent();
        active.setServiceInfo(activeInfo);
        active.setDataScopes(List.of(activeScope));
        active.setPrebuiltTools(List.of());
        active.setCustomTools(List.of());
        active.setPrompts(List.of());
        active.setMetrics(List.of());
        active.setRelations(List.of());
        active.setOntology(OntologyGraph.EMPTY);
        var activePO = new McpServiceSnapshotPO();
        activePO.setId("active");
        activePO.setServiceId(serviceId);
        activePO.setVersionNumber(1);
        activePO.setSnapshotContent(JsonUtils.toJson(active));

        var scope = new McpServiceDataScope();
        scope.setServiceId(serviceId);
        scope.setScopeType(McpDataScopeType.SUBJECT);
        scope.setReferenceId("sub-1");
        var ordersLink = new com.dati.semantic.repository.po.SubjectTablePO();
        ordersLink.setSubjectId("sub-1");
        ordersLink.setTableId("t-orders");
        ordersLink.setCreatedBy("creator-0");
        ordersLink.setCreatedAt(java.time.Instant.parse("2026-01-01T00:00:00Z"));
        var customersLink = new com.dati.semantic.repository.po.SubjectTablePO();
        customersLink.setSubjectId("sub-1");
        customersLink.setTableId("t-customers");
        customersLink.setCreatedBy("operator-9");
        customersLink.setUpdatedBy("operator-9");
        customersLink.setCreatedAt(java.time.Instant.parse("2026-01-03T04:05:06Z"));
        customersLink.setUpdatedAt(java.time.Instant.parse("2026-01-03T04:05:06Z"));
        var operator = new User();
        operator.setId("operator-9");
        operator.setDisplayName("Operator Nine");

        when(mcpServiceDAO.findById(serviceId)).thenReturn(Optional.of(testServicePO));
        when(snapshotDAO.findById("active")).thenReturn(Optional.of(activePO));
        when(dataScopeService.getDataScope(serviceId)).thenReturn(List.of(scope));
        when(subjectTableDAO.findTablesBySubjectId(eq("sub-1"), any(Pageable.class)))
            .thenReturn(new PageImpl<>(List.of(orders, customers)));
        when(subjectTableDAO.findBySubjectIdIn(any())).thenReturn(List.of(ordersLink, customersLink));
        when(tableInfoDAO.findAllById(any())).thenReturn(List.of(orders, customers));
        when(toolService.listTools(serviceId)).thenReturn(new ToolsResult(List.of(), List.of()));
        when(promptService.listPrompts(serviceId)).thenReturn(List.of());
        when(userService.getUserMap(any())).thenReturn(Map.of("operator-9", operator));

        McpServiceDiffVO diff = publishService.getDiff(serviceId);

        McpServiceChangeVO table = change(diff, McpChangeObjectType.DATA_SCOPE, "public.customers");
        assertThat(table.getAction()).isEqualTo(McpChangeAction.ADDED);
        assertThat(table.getModifiedBy()).isEqualTo("operator-9");
        assertThat(table.getModifiedByName()).isEqualTo("Operator Nine");
        assertThat(table.getModifiedAt()).isEqualTo(java.time.Instant.parse("2026-01-03T04:05:06Z"));
        assertThat(table.getBefore()).isNull();
        assertThat(table.getAfter()).containsEntry("schema", "public")
            .containsEntry("table_name", "customers")
            .containsEntry("data_source_name", "ds-1");
        assertThat(diff.getChanges()).hasSize(1);
    }

    @Test
    @DisplayName("Release summary treats a missing or empty active snapshot as a first release")
    void publish_ActiveVersionWithoutSnapshotContent_RecordsInitialSummary() {
        String serviceId = TestFixtures.TEST_MCP_SERVICE_ID;
        testServicePO.setStatus(McpServiceStatus.PUBLISHED);
        testServicePO.setActiveVersionId("snap-001");
        testServicePO.setActiveVersionNumber(1);
        when(mcpServiceDAO.findById(serviceId)).thenReturn(Optional.of(testServicePO));
        when(snapshotDAO.findMaxVersionNumberByServiceId(serviceId)).thenReturn(1);
        when(dataScopeService.getDataScope(serviceId)).thenReturn(List.of(TestFixtures.createTestDataScope()));
        when(toolService.listTools(serviceId)).thenReturn(new ToolsResult(List.of(), List.of()));
        when(promptService.listPrompts(serviceId)).thenReturn(List.of());
        when(mcpServiceDAO.save(any(McpServicePO.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(snapshotDAO.save(any(McpServiceSnapshotPO.class))).thenAnswer(invocation -> {
            McpServiceSnapshotPO po = invocation.getArgument(0);
            po.setId("snap-002");
            return po;
        });
        when(snapshotDAO.findById("snap-001")).thenReturn(Optional.empty());

        McpServiceSnapshot missingSnapshot = publishService.publish(serviceId, "Missing snapshot");

        assertThat(missingSnapshot.getChangeSummary().firstRelease()).isTrue();
        assertThat(missingSnapshot.getChangeSummary().items()).isEmpty();

        var emptySnapshot = new McpServiceSnapshotPO();
        emptySnapshot.setId("snap-002");
        emptySnapshot.setServiceId(serviceId);
        emptySnapshot.setVersionNumber(2);
        testServicePO.setActiveVersionId("snap-002");
        testServicePO.setActiveVersionNumber(2);
        when(snapshotDAO.findMaxVersionNumberByServiceId(serviceId)).thenReturn(2);
        when(snapshotDAO.findById("snap-002")).thenReturn(Optional.of(emptySnapshot));
        when(snapshotDAO.save(any(McpServiceSnapshotPO.class))).thenAnswer(invocation -> {
            McpServiceSnapshotPO po = invocation.getArgument(0);
            po.setId("snap-003");
            return po;
        });

        McpServiceSnapshot emptySnapshotResult = publishService.publish(serviceId, "Empty snapshot");

        assertThat(emptySnapshotResult.getChangeSummary().firstRelease()).isTrue();
        assertThat(emptySnapshotResult.getChangeSummary().items()).isEmpty();
    }

    @Test
    @DisplayName("Preview warns when a permission-dimension metric ships with the batch SQL tool")
    void previewPublish_WarnsAboutPermissionDimensionSqlBypassForBatchSql() {
        String serviceId = TestFixtures.TEST_MCP_SERVICE_ID;
        stubPreviewDraft(serviceId, List.of(prebuiltTool(serviceId, McpToolType.EXECUTE_QUERY_BATCH, true)),
            List.of());

        var preview = publishService.previewPublish(serviceId);

        assertThat(preview.warnings()).anySatisfy(warning -> {
            assertThat(warning.code()).isEqualTo("PERMISSION_DIMENSION_SQL_BYPASS");
            assertThat(warning.message()).contains("execute_query_batch");
        });
    }

    @Test
    @DisplayName("Preview warns when a permission-dimension metric ships with an enabled custom tool")
    void previewPublish_WarnsAboutPermissionDimensionSqlBypassForCustomTool() {
        String serviceId = TestFixtures.TEST_MCP_SERVICE_ID;
        var custom = new McpCustomTool();
        custom.setServiceId(serviceId);
        custom.setName("line_yield");
        custom.setToolType(McpToolType.PARAMETERIZED_SQL);
        custom.setEnabled(true);
        custom.setConfig(new ToolConfig.ParamSqlConfig());
        stubPreviewDraft(serviceId, List.of(), List.of(custom));

        var preview = publishService.previewPublish(serviceId);

        assertThat(preview.warnings()).anySatisfy(warning -> {
            assertThat(warning.code()).isEqualTo("PERMISSION_DIMENSION_SQL_BYPASS");
            assertThat(warning.message()).contains("line_yield");
        });
    }

    @Test
    @DisplayName("Preview does not warn about SQL bypass when every SQL tool is disabled")
    void previewPublish_DoesNotWarnWhenSqlToolsDisabled() {
        String serviceId = TestFixtures.TEST_MCP_SERVICE_ID;
        var custom = new McpCustomTool();
        custom.setServiceId(serviceId);
        custom.setName("line_yield");
        custom.setToolType(McpToolType.PARAMETERIZED_SQL);
        custom.setEnabled(false);
        custom.setConfig(new ToolConfig.ParamSqlConfig());
        stubPreviewDraft(serviceId,
            List.of(prebuiltTool(serviceId, McpToolType.EXECUTE_SQL, false),
                prebuiltTool(serviceId, McpToolType.EXECUTE_QUERY_BATCH, false)),
            List.of(custom));

        var preview = publishService.previewPublish(serviceId);

        assertThat(preview.blockers()).isEmpty();
        assertThat(preview.warnings()).extracting(SubjectPublishGate.Issue::code)
            .doesNotContain("PERMISSION_DIMENSION_SQL_BYPASS", "WRITE_TOOLS_ENABLED");
    }

    private Metric permissionRestrictedMetric() {
        var metric = new Metric();
        metric.setId("m1");
        metric.setCode("fpy");
        metric.setName("FPY");
        metric.setSubjectId("quality");
        metric.setDataSourceId("ds-1");
        metric.setMeasureExpression("SUM(pass)");
        metric.setPermissionDimension("plant");
        return metric;
    }

    private McpPrebuiltToolConfig prebuiltTool(String serviceId, McpToolType type, boolean enabled) {
        var tool = new McpPrebuiltToolConfig();
        tool.setServiceId(serviceId);
        tool.setToolType(type);
        tool.setEnabled(enabled);
        tool.setConfig(type.getDefaultConfig());
        return tool;
    }

    private void stubPreviewDraft(String serviceId, List<McpPrebuiltToolConfig> prebuilt,
                                  List<McpCustomTool> custom) {
        var scope = new McpServiceDataScope();
        scope.setServiceId(serviceId);
        scope.setScopeType(McpDataScopeType.SUBJECT);
        scope.setReferenceId("quality");
        when(mcpServiceDAO.findById(serviceId)).thenReturn(Optional.of(testServicePO));
        when(dataScopeService.getDataScope(serviceId)).thenReturn(List.of(scope));
        when(toolService.listTools(serviceId)).thenReturn(new ToolsResult(prebuilt, custom));
        when(promptService.listPrompts(serviceId)).thenReturn(List.of());
        when(metricService.getMetricsBySubjectIds(List.of("quality")))
            .thenReturn(List.of(permissionRestrictedMetric()));
        when(subjectTableDAO.findTablesBySubjectId(eq("quality"), any(Pageable.class)))
            .thenReturn(new PageImpl<>(List.of()));
    }

    @Test
    @DisplayName("Diff shows the current data source name when a renamed data source gains a table")
    void diff_RenamedDataSource_ShowsNewNameOnAddedTable() {
        String serviceId = TestFixtures.TEST_MCP_SERVICE_ID;
        testServicePO.setStatus(McpServiceStatus.PUBLISHED);
        testServicePO.setActiveVersionId("active");
        testServicePO.setActiveVersionNumber(1);

        var activeInfo = new McpServiceSnapshot.ServiceInfo();
        activeInfo.setId(serviceId);
        activeInfo.setName(testServicePO.getName());
        activeInfo.setDescription(testServicePO.getDescription());
        activeInfo.setCode(testServicePO.getCode());
        var activeScope = new McpServiceSnapshot.DataScopeDraft(serviceId, McpDataScopeType.DATA_SOURCE, "ds-1",
            McpDataScopeAccessMode.IMPORTED_TABLES, List.of(), List.of(new McpResolvedTable("ds-1", "public", "orders")));
        var active = new McpServiceSnapshot.SnapshotContent();
        active.setServiceInfo(activeInfo);
        active.setDataScopes(List.of(activeScope));
        active.setPrebuiltTools(List.of());
        active.setCustomTools(List.of());
        active.setPrompts(List.of());
        active.setMetrics(List.of());
        active.setRelations(List.of());
        active.setOntology(OntologyGraph.EMPTY);
        var activePO = new McpServiceSnapshotPO();
        activePO.setId("active");
        activePO.setServiceId(serviceId);
        activePO.setVersionNumber(1);
        activePO.setSnapshotContent(JsonUtils.toJson(active));

        var scope = new McpServiceDataScope();
        scope.setServiceId(serviceId);
        scope.setScopeType(McpDataScopeType.DATA_SOURCE);
        scope.setReferenceId("ds-1");
        var orders = new TableInfoPO();
        orders.setId("t-orders");
        orders.setDataSourceId("ds-1");
        orders.setSchema("public");
        orders.setName("orders");
        var customers = new TableInfoPO();
        customers.setId("t-customers");
        customers.setDataSourceId("ds-1");
        customers.setSchema("public");
        customers.setName("customers");
        var renamed = new DataSourcePO();
        renamed.setId("ds-1");
        renamed.setName("Warehouse renamed");

        when(mcpServiceDAO.findById(serviceId)).thenReturn(Optional.of(testServicePO));
        when(snapshotDAO.findById("active")).thenReturn(Optional.of(activePO));
        when(dataScopeService.getDataScope(serviceId)).thenReturn(List.of(scope));
        when(tableInfoDAO.findByDataSourceId("ds-1")).thenReturn(List.of(orders, customers));
        when(tableInfoDAO.findAllByDataSourceIdIn(any())).thenReturn(List.of(orders, customers));
        when(dataSourceDAO.findAllById(any())).thenReturn(List.of(renamed));
        when(toolService.listTools(serviceId)).thenReturn(new ToolsResult(List.of(), List.of()));
        when(promptService.listPrompts(serviceId)).thenReturn(List.of());

        McpServiceDiffVO diff = publishService.getDiff(serviceId);

        McpServiceChangeVO table = change(diff, McpChangeObjectType.DATA_SCOPE, "public.customers");
        assertThat(table.getAction()).isEqualTo(McpChangeAction.ADDED);
        assertThat(table.getBefore()).isNull();
        assertThat(table.getAfter()).containsEntry("data_source_name", "Warehouse renamed")
            .containsEntry("table_name", "customers");
        assertThat(diff.getChanges()).hasSize(1);
    }

    @Test
    @DisplayName("Diff shows the current concept name in an added relation after a rename")
    void diff_RenamedConcept_UsesCurrentNameInAfterContent() {
        String serviceId = TestFixtures.TEST_MCP_SERVICE_ID;
        testServicePO.setStatus(McpServiceStatus.PUBLISHED);
        testServicePO.setActiveVersionId("active");
        testServicePO.setActiveVersionNumber(1);

        var scope = new McpServiceDataScope();
        scope.setServiceId(serviceId);
        scope.setScopeType(McpDataScopeType.SUBJECT);
        scope.setReferenceId("sub-1");

        var activeInfo = new McpServiceSnapshot.ServiceInfo();
        activeInfo.setId(serviceId);
        activeInfo.setName(testServicePO.getName());
        activeInfo.setDescription(testServicePO.getDescription());
        activeInfo.setCode(testServicePO.getCode());
        var station = new OntologyGraph.Node("sub-1", "c1", "station", "Station",
            null, List.of(), null, "id", null);
        var line = new OntologyGraph.Node("sub-1", "c2", "line", "Line",
            null, List.of(), null, "id", null);
        var activeScope = new McpServiceSnapshot.DataScopeDraft(serviceId, McpDataScopeType.SUBJECT, "sub-1",
            McpDataScopeAccessMode.IMPORTED_TABLES, List.of(), List.of());
        var active = new McpServiceSnapshot.SnapshotContent();
        active.setServiceInfo(activeInfo);
        active.setDataScopes(List.of(activeScope));
        active.setPrebuiltTools(List.of());
        active.setCustomTools(List.of());
        active.setPrompts(List.of());
        active.setMetrics(List.of());
        active.setRelations(List.of());
        active.setOntology(new OntologyGraph(List.of(station, line), List.of(), List.of()));
        var activePO = new McpServiceSnapshotPO();
        activePO.setId("active");
        activePO.setServiceId(serviceId);
        activePO.setVersionNumber(1);
        activePO.setSnapshotContent(JsonUtils.toJson(active));

        var renamed = new OntologyGraph.Node("sub-1", "c1", "station", "Work station",
            null, List.of(), null, "id", null);
        var edge = new OntologyGraph.Edge("sub-1", "e1", "c1", "c2", "belongs to", null, null, null);

        when(mcpServiceDAO.findById(serviceId)).thenReturn(Optional.of(testServicePO));
        when(snapshotDAO.findById("active")).thenReturn(Optional.of(activePO));
        when(dataScopeService.getDataScope(serviceId)).thenReturn(List.of(scope));
        when(subjectTableDAO.findTablesBySubjectId(eq("sub-1"), any(Pageable.class)))
            .thenReturn(new PageImpl<>(List.of()));
        when(toolService.listTools(serviceId)).thenReturn(new ToolsResult(List.of(), List.of()));
        when(promptService.listPrompts(serviceId)).thenReturn(List.of());
        when(ontology.buildSnapshot(List.of("sub-1")))
            .thenReturn(new OntologyGraph(List.of(renamed, line), List.of(edge), List.of()));

        McpServiceDiffVO diff = publishService.getDiff(serviceId);

        McpServiceChangeVO relation = change(diff, McpChangeObjectType.CONCEPT_RELATION, "belongs to");
        assertThat(relation.getAction()).isEqualTo(McpChangeAction.ADDED);
        assertThat(relation.getBefore()).isNull();
        assertThat(relation.getAfter())
            .containsEntry("from_concept", "Work station")
            .containsEntry("to_concept", "Line");
    }
}
