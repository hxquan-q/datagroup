package com.dati.mcp.domain.service;

import com.dati.TestFixtures;
import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.McpServiceStatus;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.mcp.server.converter.ToolDefinitionConverter;
import com.dati.mcp.server.resolver.SnapshotToolResolver;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.AssistantReasoningEffort;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@DisplayName("PlaygroundChatService tests")
class PlaygroundChatServiceTest {

    private final LlmChatClient llmClient = mock(LlmChatClient.class);
    private final PlaygroundLlmClientFactory clientFactory = mock(PlaygroundLlmClientFactory.class);
    private final McpServiceDAO mcpServiceDAO = mock(McpServiceDAO.class);
    private final McpActiveSnapshotCache snapshots = mock(McpActiveSnapshotCache.class);
    private final ToolDefinitionConverter toolDefinitionConverter = mock(ToolDefinitionConverter.class);
    private final McpServiceInstructions instructions = new McpServiceInstructions(mock(DataSourceService.class));
    private final SnapshotToolResolver snapshotToolResolver = mock(SnapshotToolResolver.class);
    private final ToolParameterBinder parameterBinder = mock(ToolParameterBinder.class);
    private final ToolExecutor toolExecutor = mock(ToolExecutor.class);
    private final PermissionService permissionService = mock(PermissionService.class);

    private PublishedToolDispatcher dispatcher;
    private PlaygroundChatService service;
    private McpServicePO servicePO;
    private McpServiceSnapshot.SnapshotContent content;

    @BeforeEach
    void setUp() {
        when(toolExecutor.getToolType()).thenReturn(McpToolType.SEARCH_METADATA);
        when(permissionService.isAdmin(any())).thenAnswer(inv -> inv.getArgument(0) instanceof User user && user.isAdmin());
        dispatcher = new PublishedToolDispatcher(snapshotToolResolver, parameterBinder, List.of(toolExecutor), permissionService);
        service = new PlaygroundChatService(clientFactory, mcpServiceDAO, snapshots, toolDefinitionConverter,
            dispatcher, permissionService, new com.dati.mcp.audit.McpAuditTrail(null, new com.dati.mcp.audit.LogSpool("target/test-spool"), 30),
            instructions);

        servicePO = TestFixtures.createTestMcpServicePO();
        servicePO.setStatus(McpServiceStatus.PUBLISHED);
        servicePO.setActiveVersionId("snap-1");
        content = TestFixtures.createTestSnapshotContent();

        when(llmClient.configured()).thenReturn(true);
        when(clientFactory.create(any(), any())).thenReturn(new PlaygroundLlmClientFactory.Selection(llmClient, null));
        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.of(servicePO));
        when(snapshots.get(TestFixtures.TEST_MCP_SERVICE_ID, "snap-1")).thenReturn(content);
        when(toolDefinitionConverter.convert(any())).thenReturn(List.of(
            McpSchema.Tool.builder("search_metadata", Map.of("type", "object")).description("Search").build()));
    }

    @AfterEach
    void clearContext() {
        RequestContext.clear();
    }

    private User testUser() {
        User user = new User();
        user.setId(TestFixtures.TEST_USER_ID);
        user.setName("tester");
        user.setRole(UserRole.ADMIN);
        return user;
    }

    private static McpServiceDataScope scope(McpDataScopeType type, String referenceId) {
        var scope = new McpServiceDataScope();
        scope.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        scope.setScopeType(type);
        scope.setReferenceId(referenceId);
        return scope;
    }

    @Test
    @DisplayName("chat: direct LLM reply without tool calls returns the reply and an empty trace")
    void chat_directReply() {
        when(llmClient.chatStreaming(anyList(), anyList(), any(), any(), any()))
            .thenReturn(new LlmChatClient.ChatOutcome("直接回答", List.of()));

        // Unpublished draft edits on the service row stay out of the prompt
        servicePO.setName("Draft name");
        servicePO.setDescription("Draft description");
        try (MockedStatic<RequestContext> mocked = mockStatic(RequestContext.class)) {
            mocked.when(RequestContext::getUser).thenReturn(testUser());
            PlaygroundChatService.PlaygroundResult result =
                service.chat(TestFixtures.TEST_MCP_SERVICE_ID, List.of(), "你好");

            assertThat(result.reply()).isEqualTo("直接回答");
            assertThat(result.toolCalls()).isEmpty();
            ArgumentCaptor<List<Map<String, Object>>> messages = ArgumentCaptor.captor();
            verify(llmClient).chatStreaming(messages.capture(), anyList(), any(), any(), any());
            // The published service instructions reach the model; the console user never leaves for the external model
            assertThat(messages.getValue().getFirst().get("content")).asString()
                .contains("Read-only data service \"Test MCP Service\": Test MCP service for unit tests.", "half-open")
                .doesNotContain("tester", TestFixtures.TEST_USER_ID, "Draft name", "Draft description");
        }
    }

    @Test
    @DisplayName("chat: applies the resolved reasoning effort to the model call")
    void chat_usesResolvedReasoningEffort() {
        when(clientFactory.create("model-1", null)).thenReturn(new PlaygroundLlmClientFactory.Selection(llmClient, AssistantReasoningEffort.high));
        when(llmClient.chatStreaming(anyList(), anyList(), any(), any(), eq("high")))
            .thenReturn(new LlmChatClient.ChatOutcome("ok", List.of()));

        try (MockedStatic<RequestContext> mocked = mockStatic(RequestContext.class)) {
            mocked.when(RequestContext::getUser).thenReturn(testUser());
            service.chat(TestFixtures.TEST_MCP_SERVICE_ID, List.of(), "你好", "model-1", null, trace -> { }, delta -> { });

            verify(llmClient).chatStreaming(anyList(), anyList(), any(), any(), eq("high"));
        }
    }

    @Test
    @DisplayName("chat: tool call round executes through the pipeline and feeds the result back")
    void chat_toolRound() {
        LlmChatClient.ToolCall call = new LlmChatClient.ToolCall("call-1", "search_metadata", Map.of("keyword", "order"));
        when(llmClient.chatStreaming(anyList(), anyList(), any(), any(), any()))
            .thenReturn(new LlmChatClient.ChatOutcome(null, List.of(call)))
            .thenReturn(new LlmChatClient.ChatOutcome("共 3 张订单相关表", List.of()));

        when(snapshotToolResolver.resolve(any(), eq("search_metadata")))
            .thenReturn(Optional.of(new SnapshotToolResolver.ResolvedTool(McpToolType.SEARCH_METADATA, null, "search_metadata")));
        when(snapshotToolResolver.buildScopeItems(any(), any())).thenReturn(List.of());
        when(parameterBinder.bind(any(), any())).thenReturn(null);
        when(toolExecutor.execute(any())).thenReturn(null);

        try (MockedStatic<RequestContext> mocked = mockStatic(RequestContext.class)) {
            mocked.when(RequestContext::getUser).thenReturn(testUser());
            PlaygroundChatService.PlaygroundResult result =
                service.chat(TestFixtures.TEST_MCP_SERVICE_ID, List.of(), "有哪些订单表");

            assertThat(result.reply()).isEqualTo("共 3 张订单相关表");
            assertThat(result.toolCalls()).hasSize(1);
            assertThat(result.toolCalls().get(0).name()).isEqualTo("search_metadata");
            assertThat(result.toolCalls().get(0).success()).isTrue();
            verify(toolExecutor).execute(any());
        }
    }

    @Test
    @DisplayName("chat: tool execution failure is captured in the trace instead of crashing the round")
    void chat_toolFailure() {
        LlmChatClient.ToolCall call = new LlmChatClient.ToolCall("call-1", "search_metadata", Map.of());
        when(llmClient.chatStreaming(anyList(), anyList(), any(), any(), any()))
            .thenReturn(new LlmChatClient.ChatOutcome(null, List.of(call)))
            .thenReturn(new LlmChatClient.ChatOutcome("查询失败,换种问法试试", List.of()));

        when(snapshotToolResolver.resolve(any(), eq("search_metadata")))
            .thenReturn(Optional.of(new SnapshotToolResolver.ResolvedTool(McpToolType.SEARCH_METADATA, null, "search_metadata")));
        when(snapshotToolResolver.buildScopeItems(any(), any())).thenReturn(List.of());
        when(toolExecutor.execute(any())).thenThrow(new RuntimeException("boom"));

        try (MockedStatic<RequestContext> mocked = mockStatic(RequestContext.class)) {
            mocked.when(RequestContext::getUser).thenReturn(testUser());
            PlaygroundChatService.PlaygroundResult result =
                service.chat(TestFixtures.TEST_MCP_SERVICE_ID, List.of(), "q");

            assertThat(result.toolCalls().get(0).success()).isFalse();
            assertThat(result.toolCalls().get(0).resultPreview()).contains("boom");
            assertThat(result.reply()).isNotBlank();
        }
    }

    @Test
    @DisplayName("chat: unconfigured LLM rejects with MS022")
    void chat_llmNotConfigured() {
        when(llmClient.configured()).thenReturn(false);

        assertThatThrownBy(() -> service.chat(TestFixtures.TEST_MCP_SERVICE_ID, List.of(), "q"))
            .isInstanceOf(DatiException.class)
            .hasMessageContaining("not configured");
    }

    @Test
    @DisplayName("chat: service without an active version rejects with MS025")
    void chat_notPublished() {
        servicePO.setActiveVersionId(null);

        try (MockedStatic<RequestContext> mocked = mockStatic(RequestContext.class)) {
            mocked.when(RequestContext::getUser).thenReturn(testUser());
            assertThatThrownBy(() -> service.chat(TestFixtures.TEST_MCP_SERVICE_ID, List.of(), "q"))
                .isInstanceOf(DatiException.class)
                .hasMessageContaining("no published version");
        }
    }

    @Test
    @DisplayName("Playground rejects a disabled service even when it has an active version")
    void disabledServiceRejectsChatAndStreamingAccess() {
        servicePO.setStatus(McpServiceStatus.DISABLED);

        assertThatThrownBy(() -> service.requireAccess(TestFixtures.TEST_MCP_SERVICE_ID))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.MS_SERVICE_STATUS_INVALID));
        assertThatThrownBy(() -> service.chat(TestFixtures.TEST_MCP_SERVICE_ID, List.of(), "q"))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.MS_SERVICE_STATUS_INVALID));
        verifyNoInteractions(snapshots, toolDefinitionConverter);
        verify(toolExecutor, never()).execute(any());
        verify(llmClient, never()).chat(anyList(), anyList());
    }

    @Test
    @DisplayName("Playground requires service EDIT before reading the active snapshot")
    void chat_requiresEdit() {
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED)).when(permissionService)
            .requireMcpService(servicePO, Permission.EDIT);

        assertThatThrownBy(() -> service.requireAccess(TestFixtures.TEST_MCP_SERVICE_ID))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED));
        assertThatThrownBy(() -> service.chat(TestFixtures.TEST_MCP_SERVICE_ID, List.of(), "q"))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED));
        verifyNoInteractions(snapshots, toolDefinitionConverter);
    }

    @Test
    @DisplayName("Tool rounds use the same snapshot when the active version changes mid-chat")
    void chat_pinsSnapshotAcrossToolRounds() {
        var firstCall = new LlmChatClient.ToolCall("call-1", "search_metadata", Map.of());
        var secondCall = new LlmChatClient.ToolCall("call-2", "search_metadata", Map.of());
        when(llmClient.chatStreaming(anyList(), anyList(), any(), any(), any()))
            .thenReturn(new LlmChatClient.ChatOutcome(null, List.of(firstCall)))
            .thenReturn(new LlmChatClient.ChatOutcome(null, List.of(secondCall)))
            .thenReturn(new LlmChatClient.ChatOutcome("Done", List.of()));
        when(snapshotToolResolver.resolve(same(content), eq("search_metadata")))
            .thenReturn(Optional.of(new SnapshotToolResolver.ResolvedTool(McpToolType.SEARCH_METADATA, null, "search_metadata")));
        when(snapshotToolResolver.buildScopeItems(eq(TestFixtures.TEST_MCP_SERVICE_ID), same(content)))
            .thenReturn(List.of());
        RequestContext.setUser(testUser());
        var result = service.chat(TestFixtures.TEST_MCP_SERVICE_ID, List.of(), "q",
            trace -> servicePO.setActiveVersionId("snap-2"));

        assertThat(servicePO.getActiveVersionId()).isEqualTo("snap-2");
        assertThat(result.toolCalls()).hasSize(2).allMatch(PlaygroundChatService.ToolTrace::success);
        verify(snapshots).get(TestFixtures.TEST_MCP_SERVICE_ID, "snap-1");
        verifyNoMoreInteractions(snapshots);
    }

    @Test
    @DisplayName("a cancelled stream does not execute a tool requested by an in-flight model call")
    void stopsBeforeExecutingToolsAfterCancellation() {
        var cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        when(llmClient.chatStreaming(anyList(), anyList(), any(), any(), any())).thenAnswer(invocation -> {
            cancelled.set(true);
            return new LlmChatClient.ChatOutcome(null, List.of(
                new LlmChatClient.ToolCall("call-1", "search_metadata", Map.of())));
        });

        assertThatThrownBy(() -> service.chat(TestFixtures.TEST_MCP_SERVICE_ID, List.of(), "q",
            null, null, trace -> { }, delta -> { }, piece -> { }, cancelled::get))
            .isInstanceOf(java.util.concurrent.CancellationException.class);
        verify(toolExecutor, never()).execute(any());
    }

    @Test
    @DisplayName("chat returns the model answer after twenty-five tool rounds")
    void completesLongToolConversation() {
        var rounds = new java.util.concurrent.atomic.AtomicInteger();
        when(llmClient.chatStreaming(anyList(), anyList(), any(), any(), any())).thenAnswer(invocation -> {
            int round = rounds.incrementAndGet();
            return round <= 25
                ? new LlmChatClient.ChatOutcome(null, List.of(new LlmChatClient.ToolCall(
                    "call-" + round, "search_metadata", Map.of())))
                : new LlmChatClient.ChatOutcome("Finished all searches", List.of());
        });
        when(snapshotToolResolver.resolve(any(), eq("search_metadata")))
            .thenReturn(Optional.of(new SnapshotToolResolver.ResolvedTool(McpToolType.SEARCH_METADATA, null, "search_metadata")));
        when(snapshotToolResolver.buildScopeItems(any(), any())).thenReturn(List.of());
        RequestContext.setUser(testUser());

        var result = service.chat(TestFixtures.TEST_MCP_SERVICE_ID, List.of(), "q");
        assertThat(result.reply()).isEqualTo("Finished all searches");
        assertThat(result.toolCalls()).hasSize(25).allMatch(PlaygroundChatService.ToolTrace::success);
    }

    @Test
    @DisplayName("chat: tool calls receive only the caller's queryable subject scopes")
    void chat_toolCallScopesFollowCallerSubjects() {
        LlmChatClient.ToolCall call = new LlmChatClient.ToolCall("call-1", "search_metadata", Map.of());
        when(llmClient.chatStreaming(anyList(), anyList(), any(), any(), any()))
            .thenReturn(new LlmChatClient.ChatOutcome(null, List.of(call)))
            .thenReturn(new LlmChatClient.ChatOutcome("done", List.of()));
        when(snapshotToolResolver.resolve(any(), eq("search_metadata")))
            .thenReturn(Optional.of(new SnapshotToolResolver.ResolvedTool(McpToolType.SEARCH_METADATA, null, "search_metadata")));
        when(snapshotToolResolver.buildScopeItems(any(), any())).thenReturn(List.of(
            scope(McpDataScopeType.DATA_SOURCE, "ds-1"),
            scope(McpDataScopeType.SUBJECT, "subject-allowed"),
            scope(McpDataScopeType.SUBJECT, "subject-denied")));
        when(permissionService.canSubject("subject-allowed", Permission.VIEW)).thenReturn(true);
        when(permissionService.canSubject("subject-denied", Permission.VIEW)).thenReturn(false);
        when(parameterBinder.bind(any(), any())).thenReturn(null);
        when(toolExecutor.execute(any())).thenReturn(null);
        var reader = new User();
        reader.setId("reader-1");
        reader.setName("reader");
        reader.setRole(UserRole.USER);

        try (MockedStatic<RequestContext> mocked = mockStatic(RequestContext.class)) {
            mocked.when(RequestContext::getUser).thenReturn(reader);
            service.chat(TestFixtures.TEST_MCP_SERVICE_ID, List.of(), "q");
        }

        var captor = ArgumentCaptor.forClass(ToolExecutionContext.class);
        verify(toolExecutor).execute(captor.capture());
        assertThat(captor.getValue().scopeItems()).extracting(McpServiceDataScope::getReferenceId)
            .containsExactly("subject-allowed");
    }
}
