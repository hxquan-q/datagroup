package com.dati.semantic.domain.service;

import com.dati.common.JsonUtils;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.datasource.repository.dao.TableForeignKeyDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.McpServiceStatus;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.service.InAppSqlGuard;
import com.dati.mcp.domain.service.McpActiveSnapshotCache;
import com.dati.mcp.domain.service.PublishedToolDispatcher;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.semantic.domain.model.AssistantArtifacts;
import com.dati.semantic.domain.service.AssistantConversationService.StartedTurn;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.server.resolver.SnapshotToolResolver.ResolvedTool;
import com.dati.mcp.repository.dao.McpServiceDataScopeDAO;
import com.dati.mcp.repository.po.McpServiceDataScopePO;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.mcp.server.pojo.MetricInspection;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.AssistantArtifacts.QueryResult;
import com.dati.semantic.domain.model.AssistantMode;
import com.dati.semantic.domain.model.AssistantPageContext;
import com.dati.semantic.domain.model.AssistantTrace;
import com.dati.semantic.domain.model.AssistantTrace.Phase;
import com.dati.semantic.domain.model.AssistantTrace.ToolEvent;
import com.dati.semantic.domain.service.AssistantChatService.ChatReply;
import com.dati.semantic.repository.dao.AssistantModelDAO;
import com.dati.semantic.repository.dao.AssistantProviderDAO;
import com.dati.semantic.repository.dao.TableRelationDAO;
import com.dati.semantic.repository.dao.MetricDAO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.TermDAO;
import com.dati.semantic.repository.po.MetricPO;
import com.dati.semantic.repository.po.SubjectPO;
import com.dati.semantic.domain.model.OntologyGraph;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.data.domain.PageRequest;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.ResourceBundle;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import java.time.Duration;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("AssistantChatService tests")
class AssistantChatServiceTest {

    private AssistantChatLlmClient llmClient;
    private SubjectDAO subjectDAO;
    private MetricDAO metricDAO;
    private TermDAO termDAO;
    private MetricService metricService;
    private TermService termService;
    private PermissionService permissionService;
    private AssistantToolScope scopes;
    private AssistantGovernedQuery queries;
    private AssistantGovernedQuery.Publication publishedService;
    private AssistantGovernedQuery.Publication oldService;
    private DatasourceAssistantProposals datasources;
    private PlatformAssistantTools platformTools;
    private AssistantChatService service;
    private AssistantConfigService.ChatModel model = new AssistantConfigService.ChatModel(
        new AssistantConfigService.EffectiveConfig("http://localhost/v1", null, "chosen", "database"), null);
    private final List<String> calledTools = new ArrayList<>();
    private final long deadline = System.nanoTime() + Duration.ofMinutes(2).toNanos();

    private ChatReply chat(List<Map<String, String>> history, AssistantPageContext context, Consumer<String> deltas) {
        return chat(AssistantMode.chat, history, context, deltas);
    }

    private ChatReply chat(AssistantMode mode, List<Map<String, String>> history, AssistantPageContext context,
                           Consumer<String> deltas) {
        var started = new StartedTurn("c", "t", "attempt", mode, context, history);
        return service.chat(started, model, new AssistantConfigService.BehaviorSettings(null, 120, true, true),
            deadline, deltas, ignored -> {}, event -> {
                if (event.phase() == Phase.start) {
                    calledTools.add(event.name());
                }
            });
    }

    @BeforeEach
    void setUp() {
        llmClient = mock(AssistantChatLlmClient.class);
        subjectDAO = mock(SubjectDAO.class);
        metricDAO = mock(MetricDAO.class);
        termDAO = mock(TermDAO.class);
        metricService = mock(MetricService.class);
        termService = mock(TermService.class);
        permissionService = mock(PermissionService.class);
        scopes = mock(AssistantToolScope.class);
        queries = mock(AssistantGovernedQuery.class);
        var published = publish("1", 1);
        publishedService = new AssistantGovernedQuery.Publication("service", "1", 1, published, Set.of("s1"));
        oldService = new AssistantGovernedQuery.Publication("old-service", "1", 1, published, Set.of("s1"));
        when(queries.active("service")).thenReturn(publishedService);
        when(queries.active("old-service")).thenReturn(oldService);
        when(scopes.resolve(null, true)).thenReturn(new AssistantToolScope.Scope(null, null, false));
        var registry = new AssistantProposalRegistry(List.of(
            new CatalogFieldProposals(metricDAO, termDAO, metricService, termService, permissionService)));
        datasources = mock(DatasourceAssistantProposals.class);
        platformTools = new PlatformAssistantTools(mock(DataSourceDAO.class), mock(TableInfoDAO.class),
            mock(ColumnInfoDAO.class), mock(TableForeignKeyDAO.class), mock(SubjectTableDAO.class),
            mock(TableRelationDAO.class), mock(AssistantProviderDAO.class), mock(AssistantModelDAO.class),
            permissionService, mock(OntologyGraphService.class), datasources, mock(McpAssistantProposals.class), registry);
        service = new AssistantChatService(llmClient, subjectDAO, metricDAO, termDAO,
            permissionService, scopes, queries, platformTools);
    }

    private final McpServiceDAO services = mock(McpServiceDAO.class);
    private final McpActiveSnapshotCache snapshots = mock(McpActiveSnapshotCache.class);
    private final PublishedToolDispatcher dispatcher = mock(PublishedToolDispatcher.class);
    private final InAppSqlGuard guard = mock(InAppSqlGuard.class);
    private final AssistantPageContext selected = new AssistantPageContext(null, "service", null, null, null);

    @Test
    void recordsSubjectsSentInTheOntologyEvenWhenTheModelUsesNoTools() {
        var graph = new OntologyGraph(
            List.of(new OntologyGraph.Node("s1", "concept", "quality", "Quality",
                "Published definition", List.of(), "table", "id", "name")), List.of(), List.of());
        publishedService.content().setOntology(graph);
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any())).thenReturn(finalReply("Definition"));

        var reply = chat(List.of(Map.of("role", "user", "content", "What counts as quality?")), selected, ignored -> {});

        assertThat(reply.artifacts().sources()).isEmpty();
        assertThat(reply.referencedSubjects()).containsExactly("s1");
    }

    @Test
    void retainsPermissionChecksForSourcesBeyondTheDisplayLimit() {
        var subjects = new ArrayList<SubjectPO>();
        for (int number = 1; number <= 13; number++) {
            var subject = new SubjectPO();
            subject.setId("subject-" + number);
            subject.setName("Subject " + number);
            subjects.add(subject);
            when(permissionService.canSubject(subject.getId(), Permission.VIEW)).thenReturn(true);
        }
        when(subjectDAO.findAll()).thenReturn(subjects);
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any()))
            .thenReturn(toolCallResult("list_subjects", "{}"), finalReply("Listed the subjects"));

        var reply = chat(List.of(Map.of("role", "user", "content", "List the subjects")), null, ignored -> {});

        assertThat(reply.artifacts().sources()).hasSize(12)
            .extracting(com.dati.semantic.domain.model.AssistantArtifacts.Source::subjectId).doesNotContain("subject-13");
        assertThat(reply.referencedSubjects()).hasSize(13).contains("subject-13");
    }

    private McpServiceSnapshot.SnapshotContent publish(String version, int revision) {
        var active = com.dati.TestFixtures.createTestMcpServicePO();
        active.setStatus(McpServiceStatus.PUBLISHED);
        active.setActiveVersionId(version);
        active.setActiveVersionNumber(Integer.parseInt(version));
        when(services.findById("service")).thenReturn(Optional.of(active));
        var content = new McpServiceSnapshot.SnapshotContent();
        content.setDataScopes(List.of(new McpServiceSnapshot.DataScopeDraft("service", McpDataScopeType.SUBJECT, "s1")));
        content.setMetrics(List.of(new McpServiceSnapshot.MetricDraft("m1", "s1", "ds", "fpy", "Yield", null,
            List.of(), null, null, null, "UTC", List.of(), List.of(), null, null, null, "SELECT 1", List.of(), 10, 10, revision)));
        when(snapshots.get("service", version)).thenReturn(content);
        return content;
    }

    private void publishedChat() {
        seedCatalog();
        var draft = new McpServiceDataScopePO();
        draft.setScopeType(McpDataScopeType.SUBJECT);
        draft.setReferenceId("s2");
        var bindings = mock(McpServiceDataScopeDAO.class);
        when(bindings.findAllByServiceId("service")).thenReturn(List.of(draft));
        var resolver = new AssistantToolScope(permissionService, subjectDAO, mock(SubjectTableDAO.class),
            mock(TableInfoDAO.class), bindings);
        var governed = new AssistantGovernedQuery(services, snapshots, dispatcher, permissionService,
            new com.dati.mcp.audit.McpAuditTrail(null, new com.dati.mcp.audit.LogSpool("target/test-spool"), 30), guard);
        service = new AssistantChatService(llmClient, subjectDAO, metricDAO, termDAO,
            permissionService, resolver, governed, platformTools);
    }

    @Test
    void chatKeepsTheSelectedSubjectThroughoutPublishedToolCalls() {
        publishedChat();
        var content = publish("1", 1);
        content.setDataScopes(List.of(
            new McpServiceSnapshot.DataScopeDraft("service", McpDataScopeType.SUBJECT, "s1"),
            new McpServiceSnapshot.DataScopeDraft("service", McpDataScopeType.SUBJECT, "s2")));
        when(permissionService.canSubject("s2", Permission.VIEW)).thenReturn(true);
        var other = new SubjectPO();
        other.setId("s2");
        other.setName("Inventory");
        var original = subjectDAO.findAll().getFirst();
        when(subjectDAO.findAll()).thenReturn(List.of(original, other));
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any())).thenReturn(
            toolCallResult("list_subjects", "{}"),
            toolCallResult("search_metrics", "{\"keyword\":\"fpy\"}"), finalReply("Done"));

        var context = new AssistantPageContext("s2", "service", null, null, null);
        var reply = chat(List.of(), context, ignored -> {});
        assertThat(reply.artifacts().sources()).extracting(source -> source.id()).containsExactly("s2");
        assertThat(content.getDataScopes()).hasSize(2);
        assertThat(content.getMetrics()).hasSize(1);
    }

    @Test
    void theSelectedSubjectMustBelongToTheReadableReleaseBeforeCallingTheModel() {
        publishedChat();
        publish("1", 1);
        when(permissionService.canSubject("s2", Permission.VIEW)).thenReturn(true);
        var context = new AssistantPageContext("s2", "service", null, null, null);
        assertThatThrownBy(() -> chat(List.of(), context, ignored -> {}))
            .isInstanceOfSatisfying(DatiException.class,
                e -> assertThat(e.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED));
        verify(llmClient, never()).chat(any(), anyList(), anyList(), any(), any(), any());
    }

    @Test
    void chatListsPublishedSubjectsInsteadOfDraftBindings() {
        publishedChat();
        publish("1", 1);
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any())).thenReturn(
            toolCallResult("list_subjects", "{}"), finalReply("Done"));
        var reply = chat(List.of(), selected, ignored -> {});
        assertThat(reply.artifacts().sources()).extracting(source -> source.id()).containsExactly("s1");
    }

    @Test
    void internalSearchExplainsPublishedMatches() {
        publishedChat();
        publish("1", 1);
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any())).thenReturn(
            toolCallResult("search_metrics", "{\"keyword\":\"show fpy by station\"}"), finalReply("Done"));
        chat(List.of(), selected, ignored -> {});
        ArgumentCaptor<List<Map<String, Object>>> messages = ArgumentCaptor.captor();
        verify(llmClient, atLeastOnce()).chat(eq(model), messages.capture(), anyList(), any(), any(), any());
        assertThat(messages.getValue()).anySatisfy(message -> {
            assertThat(message.get("role")).isEqualTo("tool");
            assertThat(message.get("content").toString()).contains("match_reasons", "CODE_PHRASE");
        });
    }

    private void stubPublishedInspection() {
        publishedChat();
        var content = publish("1", 1);
        var type = McpToolType.INSPECT_METRIC;
        var inspect = new ResolvedTool(type, type.getDefaultConfig(), type.getToolName());
        when(dispatcher.resolve(content, type.getToolName())).thenReturn(Optional.of(inspect));
        var detail = new MetricInspection.MetricDetail("m1", "s1", "fpy", "Yield", null, List.of(),
            null, null, null, null, true, null, null, null, null, null, null, 1, null);
        var result = new MetricInspection(detail, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), null);
        when(dispatcher.execute(eq("service"), eq(content), eq(inspect), any(), any())).thenReturn(result);
        var scope = new McpServiceDataScope();
        scope.setScopeType(McpDataScopeType.SUBJECT);
        scope.setReferenceId("s1");
        var visible = new PublishedToolDispatcher.VisibleScopes(false, List.of(scope), List.of("s1"));
        when(dispatcher.visibleScopes("service", content)).thenReturn(visible);
        when(dispatcher.execute(eq("service"), eq(content), eq(inspect), any(), any(), eq(visible))).thenReturn(result);
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {1, 2})
    void republishingAfterInspectStopsTheTurnEvenWhenRevisionIsRestored(int revision) {
        stubPublishedInspection();
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any())).thenReturn(
            toolCallResult("search_metrics", "{}"), toolCallResult("inspect_metric", "{\"metric\":\"m1\"}"))
            .thenAnswer(invocation -> {
                publish("2", revision);
                return toolCallResult("query_metric", "{\"metric\":\"m1\"}");
            }).thenReturn(finalReply("Stale answer"));
        var reply = chat(List.of(), selected, ignored -> {});
        assertThat(reply.reply()).isNotBlank().isNotEqualTo("Stale answer");
        verify(dispatcher, never()).resolve(any(), eq(McpToolType.QUERY_METRIC.getToolName()));
        assertThat(reply.artifacts().results()).isEmpty();
        assertThat(reply.artifacts().sources()).extracting(source -> source.id()).containsExactly("m1");
        verify(llmClient, times(3)).chat(eq(model), anyList(), anyList(), any(), any(), any());
    }

    @Test
    void revokedSubjectAfterInspectionEndsTheTurnWithAnAccessNotice() {
        stubPublishedInspection();
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any())).thenReturn(
            toolCallResult("search_metrics", "{}"), toolCallResult("inspect_metric", "{\"metric\":\"m1\"}"))
            .thenAnswer(invocation -> {
                when(permissionService.canSubject("s1", Permission.VIEW)).thenReturn(false);
                return toolCallResult("query_metric", "{\"metric\":\"m1\"}");
            });
        assertAccessNoticeWithoutGatheredData();
    }

    @Test
    void theFirstDeltaRechecksHistoryEvenWhenTheCurrentQuestionHasNoService() {
        publishedChat();
        var prompt = new AssistantPageContext("s1", null, null, null, null);
        var started = new StartedTurn("c", "t", "attempt", AssistantMode.chat, prompt,
            List.of(Map.of("role", "assistant", "content", "Prior answer"), Map.of("role", "user", "content", "Explain it")),
            new AssistantArtifacts.ReadScope(Set.of("old-service"), Set.of("s1")));
        var streamed = new StringBuilder();
        when(permissionService.canMcpService("old-service", Permission.VIEW)).thenReturn(true);
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any())).thenAnswer(call -> {
            when(permissionService.canMcpService("old-service", Permission.VIEW)).thenReturn(false);
            Consumer<String> delta = call.getArgument(4);
            delta.accept("Prior answer");
            return finalReply("Prior answer");
        });
        assertThatThrownBy(() -> service.chat(started, model,
            new AssistantConfigService.BehaviorSettings(null, 120, true, true),
            deadline, streamed::append, ignored -> {}, ignored -> {}))
            .isInstanceOfSatisfying(DatiException.class, e -> assertThat(e.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED));
        assertThat(streamed).isEmpty();
    }

    @Test
    void aRevokedSubjectStopsTheFirstResponseDeltaAfterAQuery() {
        stubPublishedInspection();
        var context = new AssistantPageContext("s1", "service", null, null, null);
        var streamed = new StringBuilder();
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any())).thenReturn(
            toolCallResult("search_metrics", "{}"), toolCallResult("inspect_metric", "{\"metric\":\"m1\"}"))
            .thenAnswer(invocation -> {
                List<Map<String, Object>> history = invocation.getArgument(1);
                assertThat(history.getLast().get("content").toString()).contains("\"metric_id\":\"m1\"").doesNotContain("\"error\"");
                when(permissionService.canSubject("s1", Permission.VIEW)).thenReturn(false);
                Consumer<String> delta = invocation.getArgument(4);
                delta.accept("Restricted definition");
                return finalReply("Restricted definition");
            });
        assertThatThrownBy(() -> chat(List.of(), context, streamed::append))
            .isInstanceOfSatisfying(DatiException.class, e -> assertThat(e.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED));
        assertThat(streamed).isEmpty();
    }

    @Test
    void revokedServiceAfterInspectionEndsTheTurnWithAnAccessNotice() {
        stubPublishedInspection();
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any())).thenReturn(
            toolCallResult("search_metrics", "{}"), toolCallResult("inspect_metric", "{\"metric\":\"m1\"}"))
            .thenAnswer(invocation -> {
                doThrow(new DatiException(ErrorCode.PERMISSION_DENIED))
                    .when(permissionService).requireMcpService("service", Permission.VIEW);
                return toolCallResult("query_metric", "{\"metric\":\"m1\"}");
            });
        assertAccessNoticeWithoutGatheredData();
    }

    private void assertAccessNoticeWithoutGatheredData() {
        var streamed = new StringBuilder();
        var reply = chat(List.of(), selected, streamed::append);
        var messages = ResourceBundle.getBundle("ErrorCodeMessages", LocaleContextHolder.getLocale());
        assertThat(reply.reply()).isEqualTo(messages.getString("assistant.accessChanged"))
            .isNotEqualTo(messages.getString("assistant.versionChanged"));
        assertThat(streamed.toString()).endsWith(reply.reply());
        assertThat(reply.artifacts().sources()).isEmpty();
        assertThat(reply.artifacts().results()).isEmpty();
        assertThat(reply.referencedSubjects()).contains("s1");
        assertThat(reply.trace().tools().getLast().status()).isEqualTo(AssistantTrace.Status.failed);
        verify(dispatcher, never()).resolve(any(), eq(McpToolType.QUERY_METRIC.getToolName()));
        verify(llmClient, times(3)).chat(eq(model), anyList(), anyList(), any(), any(), any());
    }

    private void seedCatalog() {
        SubjectPO subject = new SubjectPO();
        subject.setId("s1");
        subject.setName("MES");
        when(subjectDAO.findAll()).thenReturn(List.of(subject));
        when(permissionService.canSubject("s1", Permission.VIEW)).thenReturn(true);
        MetricPO metric = new MetricPO();
        metric.setId("m1");
        metric.setSubjectId("s1");
        metric.setName("First Pass Yield");
        metric.setCode("quality_fpy");
        metric.setNumeratorExpression("count_first_pass");
        when(metricDAO.searchAssistantCatalog(List.of("s1"), "yield", PageRequest.of(0, 100))).thenReturn(List.of(metric));
        when(metricDAO.searchAssistantCatalog(List.of("s1"), "quality", PageRequest.of(0, 100))).thenReturn(List.of(metric));
        when(metricDAO.findById("m1")).thenReturn(Optional.of(metric));
        when(metricDAO.lockById("m1")).thenReturn(Optional.of(metric));
    }

    private AssistantChatLlmClient.ChatResult toolCallResult(String name, String args) {
        AssistantChatLlmClient.ToolCall call = new AssistantChatLlmClient.ToolCall("c1", name, args);
        return new AssistantChatLlmClient.ChatResult(null, List.of(call),
            Map.of("role", "assistant", "content", ""));
    }

    private static StartedTurn yieldQuestion(AssistantMode mode) {
        return new StartedTurn("c", "t", "attempt", mode, null,
            List.of(Map.of("role", "user", "content", "find yield metric")));
    }

    private AssistantChatLlmClient.ChatResult finalReply(String text) {
        return new AssistantChatLlmClient.ChatResult(text, List.of(),
            Map.of("role", "assistant", "content", text));
    }

    @Test
    void forwardsTextDeltasAndReturnsTheFinalReply() {
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any())).thenAnswer(call -> {
            java.util.function.Consumer<String> deltas = call.getArgument(4);
            deltas.accept("Found ");
            deltas.accept("FPY");
            return finalReply("Found FPY");
        });
        var chunks = new ArrayList<String>();
        ChatReply reply = chat(List.of(Map.of("role", "user", "content", "find yield metric")), null, chunks::add);
        assertThat(chunks).containsExactly("Found ", "FPY");
        assertThat(reply.reply()).isEqualTo("Found FPY");
    }

    @Test
    @DisplayName("chat loops tool calls and returns the final reply")
    void chatToolLoop() {
        seedCatalog();
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any()))
            .thenReturn(toolCallResult("search_metrics", "{\"keyword\": \"yield\"}"))
            .thenReturn(finalReply("Found the FPY metric"));

        ChatReply reply = chat(List.of(Map.of("role", "user", "content", "find yield metric")), null, ignored -> {});

        assertThat(reply.reply()).isEqualTo("Found the FPY metric");
        assertThat(reply.trace().completion()).isNull();
        assertThat(calledTools).containsExactly("search_metrics");
        verify(llmClient, times(2)).chat(eq(model), anyList(), anyList(), any(), any(), any());
        assertThat(reply.llmConfigured()).isTrue();
        assertThat(reply.artifacts().sources()).singleElement().satisfies(source -> {
            assertThat(source.id()).isEqualTo("m1");
            assertThat(source.subjectId()).isEqualTo("s1");
        });
    }

    @ParameterizedTest
    @EnumSource(AssistantMode.class)
    @DisplayName("a single question can use twenty-five tool rounds before the model answers")
    void completesLongToolConversation(AssistantMode mode) {
        seedCatalog();
        var rounds = new AtomicInteger();
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any())).thenAnswer(call -> {
            List<?> offered = call.getArgument(2);
            assertThat(offered).isNotEmpty();
            return rounds.getAndIncrement() < 25
                ? toolCallResult("search_metrics", "{\"keyword\": \"yield\"}")
                : finalReply("Finished all searches");
        });
        ChatReply reply = service.chat(yieldQuestion(mode), model,
            new AssistantConfigService.BehaviorSettings(null, 120, true, true), deadline,
            ignored -> {}, ignored -> {}, ignored -> {});
        assertThat(reply.reply()).isEqualTo("Finished all searches");
        assertThat(reply.trace().completion()).isNull();
        verify(llmClient, times(26)).chat(eq(model), anyList(), anyList(), any(), any(), any());
        assertThat(reply.trace().tools()).hasSize(25);
    }

    @Test
    @DisplayName("a model call cut off by the turn time limit still ends with an answer from the tool results")
    void timeLimitDuringToolsEndsWithAnAnswer() {
        seedCatalog();
        var toolRounds = new AtomicInteger();
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any())).thenAnswer(call -> {
            List<?> offeredTools = call.getArgument(2);
            if (offeredTools.isEmpty()) {
                return finalReply("Partial answer from the gathered results");
            }
            if (toolRounds.getAndIncrement() == 0) {
                return toolCallResult("search_metrics", "{\"keyword\": \"yield\"}");
            }
            Duration timeout = call.getArgument(3);
            Thread.sleep(timeout.toMillis() + 20);
            throw new AssistantModelAdapter.StreamTimeout();
        });

        ChatReply reply = service.chat(yieldQuestion(AssistantMode.chat), model,
            new AssistantConfigService.BehaviorSettings(null, 120, true, true),
            System.nanoTime() + Duration.ofSeconds(1).toNanos(), ignored -> {}, ignored -> {}, ignored -> {});

        assertThat(reply.reply()).isEqualTo("Partial answer from the gathered results");
        assertThat(reply.trace().completion()).isEqualTo(AssistantTrace.Completion.timeout);
        assertThat(reply.trace().tools()).hasSize(1);
        ArgumentCaptor<List<Map<String, Object>>> messages = ArgumentCaptor.captor();
        verify(llmClient, times(3)).chat(eq(model), messages.capture(), anyList(), any(), any(), any());
        assertThat(messages.getValue().getLast()).containsEntry("role", "user");
        assertThat(messages.getValue().getLast().get("content")).asString().contains("time limit");
    }

    @Test
    @DisplayName("both interrupted model streams keep their partial text")
    void toolRoundTimeoutKeepsItsPartialText() {
        seedCatalog();
        var toolRounds = new AtomicInteger();
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any())).thenAnswer(call -> {
            List<?> offeredTools = call.getArgument(2);
            Consumer<String> deltas = call.getArgument(4);
            if (offeredTools.isEmpty()) {
                deltas.accept("Start of the closing answer");
                throw new AssistantModelAdapter.StreamTimeout();
            }
            if (toolRounds.getAndIncrement() == 0) {
                return toolCallResult("search_metrics", "{\"keyword\": \"yield\"}");
            }
            deltas.accept("Partial answer already shown");
            throw new AssistantModelAdapter.StreamTimeout();
        });

        ChatReply reply = service.chat(yieldQuestion(AssistantMode.chat), model,
            new AssistantConfigService.BehaviorSettings(null, 120, true, true),
            System.nanoTime() + Duration.ofSeconds(10).toNanos(), ignored -> {}, ignored -> {}, ignored -> {});

        assertThat(reply.reply()).startsWith("Partial answer already shown\n\nStart of the closing answer").contains("本轮时限");
        assertThat(reply.trace().completion()).isEqualTo(AssistantTrace.Completion.timeout);
        assertThat(reply.trace().tools()).hasSize(1);
    }

    @Test
    @DisplayName("tool calls left when the turn time limit hits still get a tool message")
    void toolCallsLeftAtTheTimeLimitAreAnswered() {
        seedCatalog();
        when(metricDAO.searchAssistantCatalog(List.of("s1"), "yield", PageRequest.of(0, 100))).thenAnswer(call -> {
            Thread.sleep(1_600);
            return List.of();
        });
        var calls = List.of(new AssistantChatLlmClient.ToolCall("c1", "search_metrics", "{\"keyword\": \"yield\"}"),
            new AssistantChatLlmClient.ToolCall("c2", "search_metrics", "{\"keyword\": \"quality\"}"));
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any())).thenAnswer(call -> {
            List<?> offeredTools = call.getArgument(2);
            return offeredTools.isEmpty() ? finalReply("Answer without the second search")
                : new AssistantChatLlmClient.ChatResult(null, calls, Map.of("role", "assistant", "content", ""));
        });

        ChatReply reply = service.chat(yieldQuestion(AssistantMode.chat), model,
            new AssistantConfigService.BehaviorSettings(null, 120, true, true),
            System.nanoTime() + Duration.ofSeconds(2).toNanos(), ignored -> {}, ignored -> {}, ignored -> {});

        assertThat(reply.reply()).isEqualTo("Answer without the second search");
        assertThat(reply.trace().completion()).isEqualTo(AssistantTrace.Completion.timeout);
        assertThat(reply.trace().tools()).singleElement().satisfies(tool -> assertThat(tool.name()).isEqualTo("search_metrics"));
        ArgumentCaptor<List<Map<String, Object>>> messages = ArgumentCaptor.captor();
        verify(llmClient, times(2)).chat(eq(model), messages.capture(), anyList(), any(), any(), any());
        assertThat(messages.getValue()).anySatisfy(message -> {
            assertThat(message).containsEntry("role", "tool").containsEntry("tool_call_id", "c2");
            assertThat(message.get("content")).asString().contains("not executed");
        });
        verify(metricDAO, never()).searchAssistantCatalog(List.of("s1"), "quality", PageRequest.of(0, 100));
    }

    @Test
    @DisplayName("an answer cut off by the turn time limit keeps what was already written")
    void timeLimitDuringTheAnswerKeepsTheWrittenPart() {
        seedCatalog();
        var toolRounds = new AtomicInteger();
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any())).thenAnswer(call -> {
            List<?> offeredTools = call.getArgument(2);
            if (!offeredTools.isEmpty()) {
                if (toolRounds.getAndIncrement() > 0) throw new AssistantModelAdapter.StreamTimeout();
                return toolCallResult("search_metrics", "{\"keyword\": \"yield\"}");
            }
            Consumer<String> deltas = call.getArgument(4);
            deltas.accept("Partial answer");
            Duration timeout = call.getArgument(3);
            Thread.sleep(timeout.toMillis() + 20);
            throw new AssistantModelAdapter.StreamTimeout();
        });
        List<String> streamed = new ArrayList<>();

        ChatReply reply = service.chat(yieldQuestion(AssistantMode.chat), model,
            new AssistantConfigService.BehaviorSettings(null, 120, true, true),
            System.nanoTime() + Duration.ofSeconds(1).toNanos(), streamed::add, ignored -> {}, ignored -> {});

        assertThat(streamed).containsExactly("Partial answer");
        assertThat(reply.reply()).startsWith("Partial answer").contains("本轮时限");
        assertThat(reply.trace().completion()).isEqualTo(AssistantTrace.Completion.timeout);
        assertThat(reply.trace().tools()).hasSize(1);
    }

    @Test
    @DisplayName("a failing tool hands its specific reason to the model")
    void toolFailureReasonReachesTheModel() {
        seedCatalog();
        var context = new AssistantPageContext(null, "service", null, null, null);
        when(queries.search(publishedService, "yield", null)).thenReturn(List.of(
            new com.dati.mcp.server.pojo.SemanticCatalog.SemanticMetric("m1", "s1", "fpy", "Published yield",
                null, List.of(), null, null, null, null, List.of(), List.of(), 1)));
        var detail = new MetricInspection.MetricDetail("m1", "s1", "fpy", "Published yield", null, List.of(),
            null, null, null, null, true, null, null, null, null, null, null, 1, null);
        when(queries.inspect(publishedService, "m1")).thenReturn(new MetricInspection(
            detail, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), null));
        when(queries.run(eq(publishedService), eq(Map.of("metric", "m1")), anyLong()))
            .thenThrow(new DatiException(ErrorCode.INVALID_PARAMETER, "Invalid parameter: unknown dimension workshop"));
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any())).thenReturn(
            toolCallResult("search_metrics", "{\"keyword\":\"yield\"}"),
            toolCallResult("inspect_metric", "{\"metric\":\"m1\"}"),
            toolCallResult("query_metric", "{\"metric\":\"m1\"}"),
            finalReply("The workshop dimension is not available"));

        chat(List.of(Map.of("role", "user", "content", "query yield by workshop")), context, ignored -> {});

        ArgumentCaptor<List<Map<String, Object>>> messages = ArgumentCaptor.captor();
        verify(llmClient, atLeastOnce()).chat(eq(model), messages.capture(), anyList(), any(), any(), any());
        var toolContent = messages.getValue().reversed().stream()
            .filter(message -> "tool".equals(message.get("role"))).findFirst().orElseThrow().get("content").toString();
        var error = JsonUtils.parseJson(toolContent);
        assertThat(error.path("error").asText()).isEqualTo("INVALID_PARAMETER");
        assertThat(error.path("message").asText()).contains("unknown dimension workshop");
    }

    @Test
    void emitsBoundedReasoningAndSafeToolEventsWithoutRunningUnadvertisedQueryTools() {
        seedCatalog();
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any())).thenAnswer(call -> {
            Consumer<String> reasoning = call.getArgument(5);
            reasoning.accept("Checking unlabelled credential abcdef123456 " + "x".repeat(20_000));
            reasoning.accept("A second private fragment");
            return toolCallResult("query_metric",
                "{\"metric\":\"restricted-id\",\"arguments\":{\"password\":\"hidden-secret\"}}");
        }).thenReturn(toolCallResult("search_metrics", "{\"keyword\":\"arbitrary-unlabelled-secret\",\"api_key\":\"hidden-secret\"}"))
            .thenReturn(finalReply("Found it"));

        var reasoning = new ArrayList<String>();
        var events = new ArrayList<ToolEvent>();
        var result = service.chat(new StartedTurn("c", "t", "attempt", AssistantMode.chat, null, List.of()),
            model, new AssistantConfigService.BehaviorSettings(null, 120, true, true),
            deadline, ignored -> {}, reasoning::add, events::add);

        assertThat(reasoning).containsExactly("正在分析问题");
        assertThat(result.trace().reasoning()).isEqualTo(String.join("", reasoning));
        assertThat(events).hasSize(4);
        assertThat(events.get(0).phase().name()).isEqualTo("start");
        assertThat(events.get(1).status().name()).isEqualTo("failed");
        assertThat(events.get(1).id()).isEqualTo(events.get(0).id());
        assertThat(events.get(2).id()).isNotEqualTo(events.get(0).id());
        assertThat(events.get(3).phase().name()).isEqualTo("end");
        assertThat(events.get(3).status().name()).isEqualTo("succeeded");
        assertThat(events.get(3).durationMs()).isNotNegative();
        assertThat(JsonUtils.toJson(result.trace())).doesNotContain("restricted-id", "hidden-secret", "arbitrary-unlabelled-secret", "abcdef123456", "Checking");
        assertThat(JsonUtils.toJson(events)).doesNotContain("restricted-id", "hidden-secret", "arbitrary-unlabelled-secret", "abcdef123456", "Checking");
        org.mockito.Mockito.verifyNoInteractions(queries);
    }

    @Test
    void searchFindsMetricByCode() {
        seedCatalog();
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any()))
            .thenReturn(toolCallResult("search_metrics", "{\"keyword\":\"QUALITY_FPY\"}"))
            .thenReturn(finalReply("Found the metric"));
        assertThat(chat(List.of(), null, ignored -> {}).artifacts().sources())
            .extracting(source -> source.id()).containsExactly("m1");
    }

    @Test
    void aMetricOutsideThePageScopeIsNotCited() {
        seedCatalog();
        var context = new AssistantPageContext("s2", null, null, null, null);
        when(scopes.resolve(context, true)).thenReturn(new AssistantToolScope.Scope(Set.of("s2"), null, false));
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any()))
            .thenReturn(toolCallResult("get_metric_detail", "{\"id\": \"m1\"}"))
            .thenReturn(finalReply("That metric is outside this subject"));
        ChatReply reply = chat(List.of(Map.of("role", "user", "content", "show FPY")), context, ignored -> {});
        assertThat(reply.artifacts().sources()).isEmpty();
    }

    @Test
    void verifiesPageMetricBeforeSendingTheContextToTheModel() {
        seedCatalog();
        var context = JsonUtils.fromJson("{\"subject_id\":\"s1\",\"metric_id\":\"m1\"}", AssistantPageContext.class);
        var scope = new AssistantToolScope.Scope(Set.of("s1"), null, false);
        when(scopes.resolve(context, true)).thenReturn(scope);
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any()))
            .thenReturn(finalReply("Metric context"));

        chat(List.of(), context, ignored -> {});

        verify(llmClient).chat(eq(model), org.mockito.ArgumentMatchers.argThat(messages ->
            messages.getFirst().get("content").toString().contains("\"metric_id\":\"m1\"")),
            anyList(), any(), any(), any());
        var mismatched = JsonUtils.fromJson("{\"subject_id\":\"s1\",\"metric_id\":\"missing\"}", AssistantPageContext.class);
        when(scopes.resolve(mismatched, true)).thenReturn(scope);
        assertThatThrownBy(() -> chat(List.of(), mismatched, ignored -> {})).isInstanceOf(DatiException.class);
    }

    @Test
    void mcpViewerGetsPublishedMetricDetailWithoutReadingDrafts() {
        seedCatalog();
        var context = new AssistantPageContext(null, "service", null, null, null);
        var detail = new MetricInspection.MetricDetail("m1", "s1", "fpy", "Published yield", null, List.of(),
            null, null, null, null, true, null, null, null, null, null, null, 1, null);
        when(queries.detail(publishedService, "m1")).thenReturn(detail);
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any()))
            .thenReturn(toolCallResult("get_metric_detail", "{\"id\":\"m1\"}"))
            .thenReturn(finalReply("Published definition"));

        var reply = chat(List.of(Map.of("role", "user", "content", "Explain yield")), context, ignored -> {});

        verify(metricDAO, never()).findById("m1");
        assertThat(reply.artifacts().sources()).singleElement()
            .satisfies(source -> assertThat(source.label()).isEqualTo("Published yield"));
        ArgumentCaptor<List<Map<String, Object>>> messages = ArgumentCaptor.captor();
        verify(llmClient, atLeastOnce()).chat(eq(model), messages.capture(), anyList(), any(), any(), any());
        assertThat(messages.getValue()).anySatisfy(message -> {
            assertThat(message.get("role")).isEqualTo("tool");
            assertThat(JsonUtils.parseJson(message.get("content").toString()).path("revision").asInt()).isEqualTo(1);
        });
    }

    @Test
    void onlySearchThenInspectUnlocksAQueryInTheCurrentService() {
        seedCatalog();
        var context = new AssistantPageContext(null, "service", null, null, null);
        when(queries.search(publishedService, "yield", null)).thenReturn(List.of(
            new com.dati.mcp.server.pojo.SemanticCatalog.SemanticMetric("m1", "s1", "fpy", "Published yield",
                null, List.of(), null, null, null, null, List.of(), List.of(), 1)));
        var detail = new MetricInspection.MetricDetail("m1", "s1", "fpy", "Published yield", null, List.of(),
            null, null, null, null, true, null, null, null, null, null, null, 1, null);
        when(queries.detail(publishedService, "m1")).thenReturn(detail);
        when(queries.inspect(publishedService, "m1")).thenReturn(new MetricInspection(
            detail, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), null));
        String longValue = "a".repeat(300);
        var rows = new QueryResult(List.of("yield", "label", "missing"), IntStream.range(17, 38)
            .mapToObj(value -> Arrays.<Object>asList(value, longValue, null)).toList(), false);
        var replay = Map.<String, Object>of("metric", "m1", "arguments", Map.of("line", "L1"));
        when(queries.run(eq(publishedService), eq(Map.of("metric", "m1")), anyLong()))
            .thenReturn(new AssistantGovernedQuery.QueryRun(List.of(rows), replay));
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any())).thenReturn(
            toolCallResult("get_metric_detail", "{\"id\":\"m1\"}"),
            toolCallResult("inspect_metric", "{\"metric\":\"m1\"}"),
            toolCallResult("search_metrics", "{\"keyword\":\"yield\"}"),
            toolCallResult("inspect_metric", "{\"metric\":\"m1\"}"),
            toolCallResult("query_metric", "{\"metric\":\"m1\"}"),
            finalReply("The yield is 17"));

        ChatReply reply = chat(List.of(Map.of("role", "user", "content", "query yield")), context, ignored -> {});

        verify(queries).search(publishedService, "yield", null);
        verify(queries).inspect(publishedService, "m1");
        verify(queries).run(eq(publishedService), eq(Map.of("metric", "m1")), anyLong());
        assertThat(reply.artifacts().queries()).singleElement().satisfies(query -> {
            assertThat(query.arguments()).isEqualTo(replay);
            assertThat(query.subjectId()).isEqualTo("s1");
        });
        assertThat(JsonUtils.toJson(reply.trace())).doesNotContain(longValue, "label", "yield");
        assertThat(reply.artifacts().sources()).anyMatch(source -> "Published yield".equals(source.label()));
        assertThat(reply.artifacts().results()).containsExactly(rows);
        assertThat(reply.artifacts().persisted().view().results()).containsExactly(rows);
        ArgumentCaptor<List<Map<String, Object>>> modelMessages = ArgumentCaptor.captor();
        verify(llmClient, atLeastOnce()).chat(eq(model), modelMessages.capture(), anyList(), any(), any(), any());
        var toolContent = modelMessages.getValue().reversed().stream()
            .filter(message -> "tool".equals(message.get("role"))).findFirst().orElseThrow().get("content").toString();
        var modelResult = JsonUtils.parseJson(toolContent).path("results").get(0);
        assertThat(modelResult.path("row_count").asInt()).isEqualTo(21);
        assertThat(modelResult.path("truncated").asBoolean()).isTrue();
        var modelRows = modelResult.path("rows");
        assertThat(modelRows.size()).isEqualTo(20);
        assertThat(modelRows.get(0).get(0).asInt()).isEqualTo(17);
        assertThat(modelRows.get(0).get(1).asText()).isEqualTo("a".repeat(256));
        assertThat(modelRows.get(0).get(2).isNull()).isTrue();
        assertThat(modelMessages.getValue().getFirst().get("content").toString())
            .contains("<!-- query_result:1 -->", "分析报告");
    }

    @Test
    @DisplayName("a draft call without arguments tells the model what is missing instead of a bare failure")
    void draftWithoutArgumentsExplainsTheError() {
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any()))
            .thenReturn(toolCallResult("propose_platform_action", null))
            .thenReturn(finalReply("Nothing drafted"));

        ChatReply reply = chat(AssistantMode.platform, List.of(Map.of("role", "user", "content", "Create a subject")),
            null, ignored -> {});

        assertThat(reply.proposals()).isEmpty();
        ArgumentCaptor<List<Map<String, Object>>> messages = ArgumentCaptor.captor();
        verify(llmClient, atLeastOnce()).chat(eq(model), messages.capture(), anyList(), any(), any(), any());
        assertThat(messages.getValue()).filteredOn(message -> "tool".equals(message.get("role"))).singleElement()
            .satisfies(message -> assertThat(message.get("content")).asString()
                .contains("SM_ASSISTANT_INVALID_DRAFT").doesNotContain("tool execution failed"));
    }

    @Test
    @DisplayName("proposal records reach the model in the system prompt, not as a conversation message")
    void proposalRecordsJoinTheSystemPrompt() {
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any())).thenReturn(finalReply("Done"));
        String records = "[{\"kind\":\"subject_create\",\"target\":\"Sales\",\"status\":\"applied\",\"created_id\":\"s-9\"}]";

        chat(AssistantMode.platform, List.of(
            Map.of("role", "system", "content", records),
            Map.of("role", "user", "content", "Add tables to it")), null, ignored -> {});

        ArgumentCaptor<List<Map<String, Object>>> messages = ArgumentCaptor.captor();
        verify(llmClient).chat(eq(model), messages.capture(), anyList(), any(), any(), any());
        assertThat(messages.getValue()).filteredOn(message -> "system".equals(message.get("role"))).singleElement()
            .satisfies(message -> assertThat(message.get("content")).asString().contains(records));
        assertThat(messages.getValue().get(1)).containsEntry("role", "user").containsEntry("content", "Add tables to it");
    }

    @Test
    @DisplayName("the platform assistant drafts a metric edit without writing, and its tools keep their names in the trace")
    void platformAssistantDraftsWithoutWriting() {
        seedCatalog();
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any()))
            .thenReturn(toolCallResult("list_ontology", "{\"subject_id\": \"s1\"}"))
            .thenReturn(toolCallResult("propose_platform_action",
                "{\"kind\": \"metric\", \"target_id\": \"m1\", \"reason\": \"user asked\","
                    + " \"payload\": {\"field\": \"description\", \"value\": \"ratio of first-pass units\"}}"))
            .thenReturn(finalReply("Drafted the change, please confirm"));

        ChatReply reply = chat(AssistantMode.platform,
            List.of(Map.of("role", "user", "content", "update fpy description")), null, ignored -> {});

        assertThat(reply.proposals()).singleElement().satisfies(p -> {
            assertThat(p.kind()).isEqualTo("metric");
            assertThat(p.targetId()).isEqualTo("m1");
            assertThat(p.field()).isEqualTo("description");
            assertThat(p.proposedValue()).isEqualTo("ratio of first-pass units");
        });
        assertThat(calledTools).containsExactly("list_ontology", "propose_platform_action");
        verify(metricService, never()).updateMetric(any(), any());
    }

    @Test
    @DisplayName("platform assistant on an MCP service reads draft metrics via DAO instead of published snapshot")
    void platformModeOnServiceReadsDraftMetricsNotSnapshot() {
        seedCatalog();
        var context = new AssistantPageContext(null, "service", null, null, null);
        when(scopes.resolve(context, true)).thenReturn(new AssistantToolScope.Scope(Set.of("s1"), "service", true));
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any()))
            .thenReturn(toolCallResult("search_metrics", "{\"keyword\":\"yield\"}"))
            .thenReturn(toolCallResult("get_metric_detail", "{\"id\":\"m1\"}"))
            .thenReturn(finalReply("Inspected draft metric"));

        ChatReply reply = chat(AssistantMode.platform,
            List.of(Map.of("role", "user", "content", "check draft metric on this service")), context, ignored -> {});

        assertThat(reply.reply()).isEqualTo("Inspected draft metric");
        verify(metricDAO).searchAssistantCatalog(eq(List.of("s1")), eq("yield"), any(PageRequest.class));
        verify(metricDAO).findById("m1");
        verify(queries, never()).search(any(AssistantGovernedQuery.Publication.class), any(), any());
        verify(queries, never()).detail(any(AssistantGovernedQuery.Publication.class), any());
    }

    @Test
    @DisplayName("only the platform assistant is offered the tool that drafts changes")
    void writeToolsArePlatformOnly() {
        var offered = new ArrayList<List<String>>();
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any())).thenAnswer(call -> {
            List<Map<String, Object>> tools = call.getArgument(2);
            offered.add(tools.stream()
                .map(tool -> String.valueOf(((Map<?, ?>) tool.get("function")).get("name"))).toList());
            return finalReply("ok");
        });

        chat(AssistantMode.chat, List.of(Map.of("role", "user", "content", "hi")), null, ignored -> {});
        chat(AssistantMode.platform, List.of(Map.of("role", "user", "content", "hi")), null, ignored -> {});

        assertThat(offered.get(0)).isNotEmpty().doesNotContain("propose_platform_action", "describe_platform_action",
            "list_ontology", "list_remote_tables", "list_mcp_services", "inspect_mcp_service");
        assertThat(offered.get(1)).contains("propose_platform_action", "describe_platform_action", "list_ontology",
            "list_remote_tables", "list_mcp_services", "inspect_mcp_service");
    }

    @Test
    @DisplayName("the platform assistant reads the live tables of a data source")
    void platformAssistantListsRemoteTables() {
        when(datasources.remoteSchemas("ds-1")).thenReturn(List.of("mes"));
        when(datasources.remoteTables("ds-1", "mes"))
            .thenReturn(List.of(new DatasourceAssistantProposals.RemoteTable("orders", "订单", true)));
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any()))
            .thenReturn(toolCallResult("list_remote_tables", "{\"datasource_id\": \"ds-1\", \"schema\": \"mes\"}"))
            .thenReturn(finalReply("orders is already imported"));

        ChatReply reply = chat(AssistantMode.platform,
            List.of(Map.of("role", "user", "content", "which tables does MES have")), null, ignored -> {});

        assertThat(reply.trace().tools()).singleElement().satisfies(tool -> {
            assertThat(tool.name()).isEqualTo("list_remote_tables");
            assertThat(tool.status()).isEqualTo(AssistantTrace.Status.succeeded);
            assertThat(tool.output()).contains("\"count\":1");
        });
    }

    @Test
    @DisplayName("a chat-mode call to propose_platform_action drafts nothing")
    void chatModeCannotDraftChanges() {
        seedCatalog();
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any()))
            .thenReturn(toolCallResult("propose_platform_action",
                "{\"kind\": \"metric\", \"target_id\": \"m1\", \"reason\": \"r\","
                    + " \"payload\": {\"field\": \"description\", \"value\": \"x\"}}"))
            .thenReturn(finalReply("Please use the platform assistant"));

        ChatReply reply = chat(List.of(Map.of("role", "user", "content", "change it")), null, ignored -> {});

        assertThat(reply.proposals()).isEmpty();
        assertThat(reply.trace().tools()).singleElement().satisfies(tool -> {
            assertThat(tool.status()).isEqualTo(AssistantTrace.Status.failed);
            assertThat(tool.name()).isEqualTo("unknown_tool");
        });
        verify(metricDAO, never()).findById("m1");
    }

    @Test
    void metricUpdateJsonDistinguishesAnOmittedRuleFromAnExplicitClear() {
        var type = com.dati.semantic.server.pojo.request.UpdateMetricRequest.class;
        assertThat(com.dati.common.JsonUtils.fromJson("{}", type).getFirstPassDedup()).isNull();
        for (String clear : List.of("null", "{}")) {
            var rule = com.dati.common.JsonUtils.fromJson("{\"first_pass_dedup\":" + clear + "}", type).getFirstPassDedup();
            assertThat(rule).isNotNull();
            assertThat(rule.isEmpty()).isTrue();
        }
    }

    @Test
    void disablingMcpKeepsPublishedMetricCatalogButDoesNotExecuteQueries() {
        var scopeDAO = mock(McpServiceDataScopeDAO.class);
        var scopedSubject = new McpServiceDataScopePO();
        scopedSubject.setScopeType(McpDataScopeType.SUBJECT);
        scopedSubject.setReferenceId("s1");
        when(scopeDAO.findAllByServiceId("old-service")).thenReturn(List.of(scopedSubject));
        var resolver = new AssistantToolScope(permissionService, subjectDAO, mock(SubjectTableDAO.class),
            mock(TableInfoDAO.class), scopeDAO);
        var scopedChat = new AssistantChatService(llmClient, subjectDAO, metricDAO, termDAO,
            permissionService, resolver, queries, platformTools);

        when(queries.search(oldService, "yield", null)).thenReturn(List.of(
            new com.dati.mcp.server.pojo.SemanticCatalog.SemanticMetric("m1", "s1", "fpy", "Published yield",
                null, List.of(), null, null, null, null, List.of(), List.of(), 1)));
        when(llmClient.chat(eq(model), anyList(), anyList(), any(), any(), any()))
            .thenReturn(toolCallResult("search_metrics", "{\"keyword\":\"yield\"}"))
            .thenReturn(toolCallResult("query_metric", "{\"metric\":\"m1\"}"))
            .thenReturn(finalReply("Scoped answer"));
        var behavior = new AssistantConfigService.BehaviorSettings(null, 120, true, false);
        var started = new StartedTurn("c", "t", "attempt", AssistantMode.chat,
            new AssistantPageContext(null, "old-service", null, null, null), List.of());
        var reply = scopedChat.chat(started, model, behavior, deadline, ignored -> {}, ignored -> {}, ignored -> {});

        verify(queries).search(oldService, "yield", null);
        verify(metricDAO, never()).searchAssistantCatalog(anyList(), any(), any());
        verify(queries, never()).run(any(), any(), any());
        assertThat(reply.artifacts().sources()).extracting(source -> source.id()).containsExactly("m1");
    }

    @Test
    @DisplayName("chat reports not-configured without calling the model")
    void notConfigured() {
        model = new AssistantConfigService.ChatModel(
            new AssistantConfigService.EffectiveConfig(null, null, null, "environment"), null);
        ChatReply reply = chat(List.of(Map.of("role", "user", "content", "hi")), null, ignored -> {});
        assertThat(reply.llmConfigured()).isFalse();
        verify(llmClient, never()).chat(eq(model), anyList(), anyList(), any(), any(), any());
    }
}
