package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.datasource.repository.dao.TableForeignKeyDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.mcp.domain.model.McpQaSourceType;
import com.dati.mcp.domain.model.McpQaTriageStatus;
import com.dati.mcp.domain.service.McpQaLogService;
import com.dati.mcp.domain.service.McpQaLogTriageService;
import com.dati.mcp.repository.dao.McpQaLogDAO;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.po.McpQaLogPO;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.AssistantArtifacts;
import com.dati.semantic.domain.model.AssistantArtifacts.Persisted;
import com.dati.semantic.domain.model.AssistantArtifacts.ReadScope;
import com.dati.semantic.domain.model.AssistantMode;
import com.dati.semantic.domain.model.AssistantTrace;
import com.dati.semantic.domain.service.AssistantChatService.ChatReply;
import com.dati.semantic.repository.dao.AssistantModelDAO;
import com.dati.semantic.repository.dao.AssistantProviderDAO;
import com.dati.semantic.repository.dao.MetricDAO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.semantic.repository.dao.TableRelationDAO;
import com.dati.semantic.repository.dao.TermDAO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("Assistant CHAT_FEEDBACK edit scope tests")
class AssistantFeedbackScopeTest {

    @Mock private AssistantChatLlmClient llmClient;
    @Mock private SubjectDAO subjectDAO;
    @Mock private MetricDAO metricDAO;
    @Mock private TermDAO termDAO;
    @Mock private PermissionService permissionService;
    @Mock private AssistantToolScope scopes;
    @Mock private AssistantGovernedQuery queries;
    @Mock private DataSourceDAO dataSourceDAO;
    @Mock private TableInfoDAO tableInfoDAO;
    @Mock private ColumnInfoDAO columnInfoDAO;
    @Mock private TableForeignKeyDAO tableForeignKeyDAO;
    @Mock private SubjectTableDAO subjectTableDAO;
    @Mock private TableRelationDAO tableRelationDAO;
    @Mock private AssistantProviderDAO providerDAO;
    @Mock private AssistantModelDAO modelDAO;
    @Mock private OntologyGraphService ontologyGraph;
    @Mock private DatasourceAssistantProposals datasources;
    @Mock private McpAssistantProposals mcpServices;
    @Mock private McpQaLogService qaLogService;
    @Mock private McpQaLogDAO qaLogDAO;
    @Mock private McpServiceDAO serviceDAO;
    @Mock private McpQaLogTriageService triageService;

    private final AssistantConfigService.ChatModel model = new AssistantConfigService.ChatModel(
        new AssistantConfigService.EffectiveConfig("http://localhost/v1", null, "chosen", "database"), null);
    private PlatformAssistantTools platformTools;
    private AssistantChatService service;

    @BeforeEach
    void setUp() {
        var qaHandler = new QaLogAssistantProposals(qaLogDAO, serviceDAO, triageService, permissionService);
        var registry = new AssistantProposalRegistry(List.of(qaHandler));
        platformTools = new PlatformAssistantTools(
            dataSourceDAO, tableInfoDAO, columnInfoDAO, tableForeignKeyDAO,
            subjectTableDAO, tableRelationDAO, providerDAO, modelDAO, permissionService, ontologyGraph,
            datasources, mcpServices, registry);
        platformTools.setQaLogService(qaLogService);
        platformTools.setQaLogAssistantProposals(qaHandler);
        when(scopes.resolve(null, true)).thenReturn(new AssistantToolScope.Scope(null, null, false));
        service = new AssistantChatService(llmClient, subjectDAO, metricDAO, termDAO,
            permissionService, scopes, queries, platformTools);
    }

    @Test
    @DisplayName("read scope keeps the two-argument constructor and defaults missing edit service ids")
    void readScopeKeepsTwoArgConstructorAndDefaultsMissingField() {
        var legacy = new ReadScope(Set.of("svc-1"), Set.of("sub-1"));
        assertThat(legacy.serviceIds()).containsExactly("svc-1");
        assertThat(legacy.subjectIds()).containsExactly("sub-1");
        assertThat(legacy.editServiceIds()).isEmpty();

        var stored = JsonUtils.fromJson("""
            {"sources":[],"results":[],"queries":[],
             "read_scope":{"service_ids":["svc-1"],"subject_ids":["sub-1"]}}
            """, Persisted.class);
        assertThat(stored.readScope()).isEqualTo(legacy);
        assertThat(ReadScope.EMPTY.editServiceIds()).isEmpty();
        assertThat(new ReadScope(Set.of(), Set.of(), null).editServiceIds()).isEmpty();
    }

    @Test
    @DisplayName("persisted read scope keeps edit service ids for later turns")
    void persistedReadScopeKeepsEditServiceIds() {
        var scope = new ReadScope(Set.of("svc-1"), Set.of("sub-1"), Set.of("svc-2"));
        var persisted = new AssistantArtifacts(List.of(), List.of(), List.of())
            .persisted(AssistantTrace.EMPTY, scope);

        String json = JsonUtils.toJson(persisted);

        assertThat(json).contains("edit_service_ids");
        assertThat(JsonUtils.fromJson(json, Persisted.class).readScope()).isEqualTo(scope);
    }

    @Test
    @DisplayName("list_qa_logs registers EDIT for the service of a returned CHAT_FEEDBACK row")
    void listLogsRegistersChatFeedbackService() {
        when(qaLogService.listByIds("svc-1", List.of("log-fb")))
            .thenReturn(List.of(qaRow("log-fb", "svc-1", McpQaSourceType.CHAT_FEEDBACK)));
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any()))
            .thenReturn(toolCallResult("list_qa_logs", "{\"service_id\":\"svc-1\",\"log_ids\":[\"log-fb\"]}"))
            .thenReturn(finalReply("Read the feedback"));

        ChatReply reply = platformChat();

        assertThat(reply.editServiceIds()).containsExactly("svc-1");
    }

    @Test
    @DisplayName("list_qa_logs does not register EDIT when only external logs are returned")
    void listLogsDoesNotRegisterExternalLogsOnly() {
        when(qaLogService.list(eq("svc-1"), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(),
                any(Pageable.class)))
            .thenReturn(new PageImpl<>(List.of(qaRow("log-ext", "svc-1", McpQaSourceType.MCP_CLIENT))));
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any()))
            .thenReturn(toolCallResult("list_qa_logs", "{\"service_id\":\"svc-1\"}"))
            .thenReturn(finalReply("Read external logs"));

        ChatReply reply = platformChat();

        assertThat(reply.editServiceIds()).isEmpty();
    }

    @Test
    @DisplayName("list_qa_logs registers EDIT when CHAT_FEEDBACK is mixed with external logs")
    void listLogsRegistersChatFeedbackMixedWithExternalLogs() {
        when(qaLogService.list(eq("svc-1"), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(),
                any(Pageable.class)))
            .thenReturn(new PageImpl<>(List.of(
                qaRow("log-ext", "svc-1", McpQaSourceType.MCP_CLIENT),
                qaRow("log-fb", "svc-1", McpQaSourceType.CHAT_FEEDBACK))));
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any()))
            .thenReturn(toolCallResult("list_qa_logs", "{\"service_id\":\"svc-1\"}"))
            .thenReturn(finalReply("Read mixed logs"));

        ChatReply reply = platformChat();

        assertThat(reply.editServiceIds()).containsExactly("svc-1");
    }

    @Test
    @DisplayName("only rows returned within the limit count as read CHAT_FEEDBACK")
    void truncatedChatFeedbackRowIsNotRegistered() {
        var rows = new ArrayList<McpQaLogPO>();
        for (int i = 0; i < 20; i++) {
            rows.add(qaRow("ext-" + i, "svc-1", McpQaSourceType.MCP_CLIENT));
        }
        rows.add(qaRow("fb-20", "svc-1", McpQaSourceType.CHAT_FEEDBACK));
        when(qaLogService.listByIds(eq("svc-1"), anyList())).thenReturn(rows);
        Set<String> seen = new LinkedHashSet<>();

        platformTools.listQaLogs("svc-1", List.of("ids"), null, null, null, 20, seen::add);
        assertThat(seen).isEmpty();

        rows.remove(0);
        platformTools.listQaLogs("svc-1", List.of("ids"), null, null, null, 20, seen::add);
        assertThat(seen).containsExactly("svc-1");
    }

    @Test
    @DisplayName("drafting qa_log_triage for a stored CHAT_FEEDBACK row registers that service for EDIT")
    void draftingFeedbackTriageRegistersEditService() {
        var row = qaRow("log-fb", "svc-1", McpQaSourceType.CHAT_FEEDBACK);
        when(qaLogDAO.findById("log-fb")).thenReturn(Optional.of(row));
        when(serviceDAO.findById("svc-1")).thenReturn(Optional.of(service()));
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any()))
            .thenReturn(toolCallResult("propose_platform_action", """
                {"kind":"qa_log_triage","target_id":"log-fb","reason":"recheck","payload":{"target_status":"OPEN"}}
                """))
            .thenReturn(finalReply("Drafted triage"));

        ChatReply reply = platformChat();

        assertThat(reply.proposals()).singleElement().satisfies(proposal -> {
            assertThat(proposal.kind()).isEqualTo("qa_log_triage");
            assertThat(proposal.targetId()).isEqualTo("log-fb");
        });
        assertThat(reply.editServiceIds()).containsExactly("svc-1");
    }

    @Test
    @DisplayName("drafting qa_log_triage for an external log does not register EDIT")
    void draftingExternalTriageDoesNotRegisterEditService() {
        var row = qaRow("log-ext", "svc-1", McpQaSourceType.MCP_CLIENT);
        when(qaLogDAO.findById("log-ext")).thenReturn(Optional.of(row));
        when(serviceDAO.findById("svc-1")).thenReturn(Optional.of(service()));
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any()))
            .thenReturn(toolCallResult("propose_platform_action", """
                {"kind":"qa_log_triage","target_id":"log-ext","reason":"recheck","payload":{"target_status":"OPEN"}}
                """))
            .thenReturn(finalReply("Drafted external triage"));

        ChatReply reply = platformChat();

        assertThat(reply.proposals()).hasSize(1);
        assertThat(reply.editServiceIds()).isEmpty();
    }

    @Test
    @DisplayName("a rejected qa_log_triage draft does not register EDIT")
    void rejectedFeedbackTriageDoesNotRegisterEditService() {
        var row = qaRow("log-fb", "svc-1", McpQaSourceType.CHAT_FEEDBACK);
        when(qaLogDAO.findById("log-fb")).thenReturn(Optional.of(row));
        when(serviceDAO.findById("svc-1")).thenReturn(Optional.of(service()));
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED)).when(permissionService)
            .requireMcpService(any(McpServicePO.class), eq(Permission.EDIT));
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any()))
            .thenReturn(toolCallResult("propose_platform_action", """
                {"kind":"qa_log_triage","target_id":"log-fb","reason":"recheck","payload":{"target_status":"OPEN"}}
                """))
            .thenReturn(finalReply("Could not draft triage"));

        ChatReply reply = platformChat();

        assertThat(reply.proposals()).isEmpty();
        assertThat(reply.editServiceIds()).isEmpty();
    }

    private ChatReply platformChat() {
        var started = new AssistantConversationService.StartedTurn("c", "t", "attempt", AssistantMode.platform,
            null, List.of(Map.of("role", "user", "content", "Investigate QA feedback")));
        return service.chat(started, model,
            new AssistantConfigService.BehaviorSettings(null, 120, true, true),
            System.nanoTime() + Duration.ofMinutes(2).toNanos(), ignored -> {}, ignored -> {}, ignored -> {});
    }

    private static McpServicePO service() {
        var service = new McpServicePO();
        service.setId("svc-1");
        service.setName("MES QA");
        return service;
    }

    private static McpQaLogPO qaRow(String id, String serviceId, McpQaSourceType source) {
        var row = new McpQaLogPO();
        row.setId(id);
        row.setServiceId(serviceId);
        row.setSourceType(source);
        row.setTriageStatus(McpQaTriageStatus.OPEN);
        row.setQuestion("How many widgets?");
        row.setAnswerSummary("No answer");
        row.setKnowledgeGaps("missing metric");
        row.setCreatedAt(Instant.parse("2026-12-20T01:00:00Z"));
        row.setUpdatedAt(Instant.parse("2026-12-20T01:00:00Z"));
        return row;
    }

    private static AssistantChatLlmClient.ChatResult toolCallResult(String name, String args) {
        var call = new AssistantChatLlmClient.ToolCall("c1", name, args);
        return new AssistantChatLlmClient.ChatResult(null, List.of(call),
            Map.of("role", "assistant", "content", ""));
    }

    private static AssistantChatLlmClient.ChatResult finalReply(String text) {
        return new AssistantChatLlmClient.ChatResult(text, List.of(),
            Map.of("role", "assistant", "content", text));
    }
}
