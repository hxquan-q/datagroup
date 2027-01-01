package com.dati.semantic.domain.service;

import com.dati.common.JsonUtils;
import com.dati.base.exception.ErrorCode;
import com.dati.mcp.domain.model.McpServiceSnapshot.SnapshotContent;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.domain.service.InAppSqlGuard.SourceTable;
import com.dati.mcp.domain.service.ToolExecuteException;
import com.dati.mcp.server.pojo.JoinCheck;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.AssistantArtifacts.QueryKind;
import com.dati.semantic.domain.model.AssistantArtifacts.QueryResult;
import com.dati.semantic.domain.model.AssistantArtifacts.SqlEvidence;
import com.dati.semantic.domain.model.AssistantMode;
import com.dati.semantic.domain.model.AssistantPageContext;
import com.dati.semantic.domain.model.AssistantTrace;
import com.dati.semantic.domain.service.AssistantChatLlmClient.ChatResult;
import com.dati.semantic.domain.service.AssistantChatLlmClient.ToolCall;
import com.dati.semantic.domain.service.AssistantChatService.ChatReply;
import com.dati.semantic.domain.service.AssistantGovernedQuery.Publication;
import com.dati.semantic.domain.service.AssistantGovernedQuery.SqlRun;
import com.dati.semantic.domain.service.AssistantGovernedQuery.TableCatalog;
import com.dati.semantic.domain.service.AssistantGovernedQuery.ToolRefused;
import com.dati.semantic.repository.dao.MetricDAO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.TermDAO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("SQL tools of the in-app assistant")
class AssistantSqlToolsTest {
    private static final Set<String> SQL_TOOLS = Set.of("search_tables", "get_table_schema", "execute_sql");
    private static final SourceTable ORDERS = new SourceTable("ds", "shop", "orders");
    private final AssistantChatLlmClient model = mock(AssistantChatLlmClient.class);
    private final AssistantGovernedQuery queries = mock(AssistantGovernedQuery.class);
    private final PermissionService permissions = mock(PermissionService.class);
    private final AssistantChatService service = new AssistantChatService(model, mock(SubjectDAO.class), mock(MetricDAO.class),
        mock(TermDAO.class), permissions, mock(AssistantToolScope.class), queries, mock(PlatformAssistantTools.class));
    private final Publication publication = new Publication("service", "v1", 1, new SnapshotContent(), Set.of("s1", "s2"));
    private final Set<String> offered = new HashSet<>();
    private final List<JsonNode> toolResults = new ArrayList<>();
    private final List<AssistantTrace.ToolEvent> events = new ArrayList<>();
    private String systemPrompt;
    private String sqlDescription;

    @BeforeEach
    void setUp() {
        when(queries.active("service")).thenReturn(publication);
        when(queries.sqlAvailable(publication)).thenReturn(true);
        when(permissions.canSubject(any(), any())).thenReturn(true);
        when(queries.describeTables(eq(publication), eq("ds"), any(), anyLong())).thenReturn(
            new TableCatalog(Map.of("tables", List.of(), "relations", List.of()), Set.of(ORDERS), Set.of("s1")));
        when(queries.searchTables(eq(publication), any(), anyLong())).thenReturn(
            new TableCatalog(Map.of("tables", List.of(), "relations", List.of()), Set.of(), Set.of()));
    }

    private ChatReply chat(boolean mcpEnabled, ToolCall... calls) {
        var pending = List.of(calls).iterator();
        doAnswer(call -> {
            List<Map<String, Object>> messages = call.getArgument(1);
            systemPrompt = messages.getFirst().get("content").toString();
            List<Map<String, Object>> schemas = call.getArgument(2);
            schemas.forEach(schema -> {
                var function = (Map<?, ?>) schema.get("function");
                offered.add(function.get("name").toString());
                if ("execute_sql".equals(function.get("name"))) {
                    sqlDescription = function.get("description").toString();
                }
            });
            if ("tool".equals(messages.getLast().get("role"))) {
                toolResults.add(JsonUtils.parseJson(messages.getLast().get("content").toString()));
            }
            return pending.hasNext() ? new ChatResult(null, List.of(pending.next()), Map.of("role", "assistant"))
                : new ChatResult("Done", List.of(), Map.of("role", "assistant"));
        }).when(model).chat(any(), any(), any(), any(), any(), any());
        var started = new AssistantConversationService.StartedTurn("c", "t", "attempt", AssistantMode.chat,
            new AssistantPageContext(null, "service", null, null, null), List.of(Map.of("role", "user", "content", "How much?")));
        return service.chat(started,
            new AssistantConfigService.ChatModel(new AssistantConfigService.EffectiveConfig("http://localhost/v1", null, "m", "database"), null),
            new AssistantConfigService.BehaviorSettings(null, 120, true, mcpEnabled),
            System.nanoTime() + Duration.ofMinutes(2).toNanos(), ignored -> {}, ignored -> {}, events::add);
    }

    private static ToolCall schema() {
        return new ToolCall("c", "get_table_schema", "{\"data_source_id\":\"ds\",\"tables\":[{\"table\":\"orders\"}]}");
    }

    private static ToolCall sql(String sql) {
        return new ToolCall("c", "execute_sql", JsonUtils.toJson(Map.of("data_source_id", "ds", "sql", sql)));
    }

    private static SqlRun run(String sql) {
        var evidence = new SqlEvidence(sql, "Shop", List.of("shop.orders"), "2026-12-29T00:00:00Z", 50, 1, JoinCheck.unverified);
        return new SqlRun(new QueryResult(QueryKind.sql, List.of("n"), List.of(List.of(1)), false, false, null, evidence),
            Map.of("data_source_id", "ds", "sql", sql), Set.of("s1", "s2"), "s1");
    }

    private static ToolRefused refused(ToolError error, String detail) {
        return new ToolRefused(ErrorCode.INVALID_PARAMETER, new ToolExecuteException(error, detail));
    }

    @Test
    void offeredOnlyWhenPublishedAndQueryingIsAllowed() {
        chat(true);
        assertThat(offered).containsAll(SQL_TOOLS);
        offered.clear();
        chat(false);
        assertThat(offered).isNotEmpty().doesNotContainAnyElementsOf(SQL_TOOLS);
        when(queries.sqlAvailable(publication)).thenReturn(false);
        chat(true, sql("SELECT 1"));
        assertThat(offered).contains("query_metric").doesNotContainAnyElementsOf(SQL_TOOLS);
        assertThat(toolResults.getLast().path("error").asText()).contains("unavailable");
        verify(queries, never()).runSql(any(), any(), any(), any(), any());
    }

    @Test
    void aResultKeepsItsReplayArgumentsAndEverySubjectItRead() {
        when(queries.runSql(eq(publication), eq("ds"), eq("SELECT 1"), eq(Set.of(ORDERS)), anyLong())).thenReturn(run("SELECT 1"));
        var reply = chat(true, schema(), sql("SELECT 1"));
        assertThat(reply.artifacts().results()).singleElement().satisfies(result -> assertThat(result.kind()).isEqualTo(QueryKind.sql));
        assertThat(reply.artifacts().queries()).singleElement().satisfies(query -> {
            assertThat(query.kind()).isEqualTo(QueryKind.sql);
            assertThat(query.arguments()).containsEntry("sql", "SELECT 1");
        });
        assertThat(reply.referencedSubjects()).containsExactlyInAnyOrder("s1", "s2");
        assertThat(toolResults.getLast().path("results").path(0).path("join_check").asText()).isEqualTo("unverified");
    }

    @Test
    void theModelSeesTheOriginalToolErrorAndMessage() {
        when(queries.runSql(any(), any(), any(), any(), any())).thenThrow(refused(ToolError.SENSITIVE_COLUMN, "phone"));
        chat(true, schema(), sql("SELECT phone FROM customers"));
        assertThat(toolResults.getLast().path("error").asText()).isEqualTo("SENSITIVE_COLUMN");
        assertThat(toolResults.getLast().path("message").asText()).startsWith("Ad hoc SQL cannot read").contains("phone");
    }

    private static JsonNode tools(ChatReply reply) {
        return JsonUtils.parseJson(JsonUtils.toJson(reply.trace())).path("tools");
    }

    @Test
    void aFailedToolCarriesTheErrorNameButNoMessage() {
        when(queries.runSql(any(), any(), any(), any(), any()))
            .thenThrow(refused(ToolError.SENSITIVE_COLUMN, "secret_table.phone"))
            .thenThrow(new com.dati.base.exception.DatiException(ErrorCode.MS_TOOL_DISABLED, "secret_table"))
            .thenThrow(new IllegalStateException("secret_table"));
        var reply = chat(true, schema(), sql("a"), sql("b"), sql("c"), sql("d"), new ToolCall("c", "SENSITIVE_COLUMN", "{}"));
        var tools = tools(reply);
        assertThat(tools.get(0).has("error_code")).isTrue();
        assertThat(tools.get(0).path("error_code").isNull()).isTrue();
        assertThat(tools.get(1).path("error_code").asText()).isEqualTo("SENSITIVE_COLUMN");
        assertThat(tools.get(2).path("error_code").asText()).isEqualTo("MS_TOOL_DISABLED");
        assertThat(tools.get(3).path("error_code").asText()).isEqualTo("TOOL_FAILED");
        // The fourth statement meets the limit of failed attempts.
        assertThat(tools.get(4).path("error_code").asText()).isEqualTo("QUERY_LIMIT_REACHED");
        assertThat(tools.get(5).path("error_code").asText()).isEqualTo("TOOL_FAILED");
        assertThat(tools.toString()).doesNotContain("secret_table");

        var ends = events.stream().map(event -> JsonUtils.parseJson(JsonUtils.toJson(event)))
            .filter(event -> "end".equals(event.path("phase").asText())).toList();
        assertThat(ends).hasSize(6);
        assertThat(ends.get(0).has("error_code")).isTrue();
        assertThat(ends.get(0).path("error_code").isNull()).isTrue();
        assertThat(ends.get(1).path("error_code").asText()).isEqualTo("SENSITIVE_COLUMN");
    }

    @Test
    void storedTracesWithoutAnErrorCodeStillRead() {
        var trace = JsonUtils.fromJson("{\"reasoning\":null,\"tools\":[{\"id\":\"1\",\"name\":\"execute_sql\",\"arguments\":null,"
            + "\"status\":\"failed\",\"output\":\"x\",\"duration_ms\":3}],\"completion\":null}", AssistantTrace.class);
        assertThat(trace.tools()).singleElement().satisfies(tool -> assertThat(tool.durationMs()).isEqualTo(3));
        assertThat(JsonUtils.toJson(trace)).contains("\"error_code\":null");
    }

    @Test
    void losingAccessDuringATurnIsReportedAsAPermissionFailure() {
        when(queries.active("service")).thenReturn(publication)
            .thenThrow(new com.dati.base.exception.DatiException(ErrorCode.PERMISSION_DENIED));
        assertThat(tools(chat(true, schema())).path(0).path("error_code").asText()).isEqualTo("PERMISSION_DENIED");
    }

    @Test
    void threeSuccessfulQueriesPerTurn() {
        when(queries.runSql(any(), any(), any(), any(), any())).thenReturn(run("SELECT 1"));
        var reply = chat(true, schema(), sql("a"), sql("b"), sql("c"), sql("d"));
        verify(queries, times(3)).runSql(any(), any(), any(), any(), any());
        assertThat(toolResults.getLast().path("error").asText()).isEqualTo("query limit reached");
        assertThat(tools(reply).path(4).path("error_code").asText()).isEqualTo("QUERY_LIMIT_REACHED");
        assertThat(reply.artifacts().results()).hasSize(3);
    }

    @Test
    void threeFailedSqlAttemptsPerTurnDoNotUseUpQueries() {
        when(queries.runSql(any(), any(), any(), any(), any())).thenReturn(run("SELECT 1"))
            .thenThrow(refused(ToolError.SQL_EXECUTION_ERROR, "bad"));
        var reply = chat(true, schema(), sql("a"), sql("b"), sql("c"), sql("d"), sql("e"));
        verify(queries, times(4)).runSql(any(), any(), any(), any(), any());
        assertThat(toolResults.getLast().path("error").asText()).isEqualTo("SQL attempt limit reached");
        assertThat(reply.artifacts().results()).hasSize(1);
    }

    @Test
    void aNewVersionStopsTheTurnBeforeSqlRuns() {
        var next = new Publication("service", "v2", 2, new SnapshotContent(), Set.of("s1", "s2"));
        when(queries.active("service")).thenReturn(publication, publication, next);
        var reply = chat(true, schema(), sql("SELECT 1"));
        assertThat(reply.reply()).isNotEqualTo("Done");
        verify(queries, never()).runSql(any(), any(), any(), any(), any());
    }

    @Test
    void everyFailureNameThatReachesTheTraceIsAConstant() {
        for (var error : ToolError.values()) {
            doThrow(refused(error, "secret_table")).when(queries).describeTables(any(), any(), any(), any());
            assertThat(tools(chat(true, schema())).path(0).path("error_code").asText()).isEqualTo(error.name());
        }
    }

    @Test
    void theSqlToolSaysWhichNamesItMayRead() {
        chat(true);
        assertThat(sqlDescription).contains("product", "organization", "people").doesNotContain("email or name");
    }

    @Test
    void thePromptPutsMetricsFirstAndForbidsWorkarounds() {
        chat(true);
        assertThat(systemPrompt).contains("search_tables → get_table_schema", "不是经过认证的指标口径", "不要重复提交同一条 SQL",
            "不得换写法", "<!-- query_result:1 -->");
    }
}
