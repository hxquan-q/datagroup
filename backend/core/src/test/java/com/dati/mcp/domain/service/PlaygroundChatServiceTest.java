package com.dati.mcp.domain.service;

import com.dati.TestFixtures;
import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.dao.McpServiceSnapshotDAO;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.mcp.server.converter.ToolDefinitionConverter;
import com.dati.mcp.server.resolver.SnapshotToolResolver;
import com.dati.permission.domain.service.PermissionService;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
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
    private final McpServiceSnapshotDAO snapshotDAO = mock(McpServiceSnapshotDAO.class);
    private final ToolDefinitionConverter toolDefinitionConverter = mock(ToolDefinitionConverter.class);
    private final SnapshotToolResolver snapshotToolResolver = mock(SnapshotToolResolver.class);
    private final ToolParameterBinder parameterBinder = mock(ToolParameterBinder.class);
    private final ToolExecutor toolExecutor = mock(ToolExecutor.class);
    private final PermissionService permissionService = mock(PermissionService.class);

    private PlaygroundChatService service;
    private McpServicePO servicePO;
    private McpServiceSnapshot.SnapshotContent content;

    @BeforeEach
    void setUp() {
        service = new PlaygroundChatService(llmClient, clientFactory, mcpServiceDAO, snapshotDAO, toolDefinitionConverter,
            snapshotToolResolver, parameterBinder, List.of(toolExecutor), permissionService, 6);

        servicePO = TestFixtures.createTestMcpServicePO();
        servicePO.setActiveVersionId("snap-1");
        content = TestFixtures.createTestSnapshotContent();

        when(llmClient.configured()).thenReturn(true);
        lenient().when(clientFactory.create(any())).thenReturn(llmClient);
        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.of(servicePO));
        when(snapshotDAO.findById("snap-1")).thenReturn(Optional.of(TestFixtures.createTestSnapshotPO()));
        when(toolDefinitionConverter.convert(any(), eq(false))).thenReturn(List.of(
            McpSchema.Tool.builder("search_metadata", Map.of("type", "object")).description("Search").build()));
    }

    private User testUser() {
        User user = new User();
        user.setId(TestFixtures.TEST_USER_ID);
        user.setName("tester");
        return user;
    }

    @Test
    @DisplayName("chat: direct LLM reply without tool calls returns the reply and an empty trace")
    void chat_directReply() {
        when(llmClient.chatStreaming(anyList(), anyList(), any(), any()))
            .thenReturn(new LlmChatClient.ChatOutcome("直接回答", List.of()));

        try (MockedStatic<RequestContext> mocked = mockStatic(RequestContext.class)) {
            mocked.when(RequestContext::getUser).thenReturn(testUser());
            PlaygroundChatService.PlaygroundResult result =
                service.chat(TestFixtures.TEST_MCP_SERVICE_ID, List.of(), "你好");

            assertThat(result.reply()).isEqualTo("直接回答");
            assertThat(result.toolCalls()).isEmpty();
        }
    }

    @Test
    @DisplayName("chat: tool call round executes through the pipeline and feeds the result back")
    void chat_toolRound() {
        when(toolExecutor.getToolType()).thenReturn(McpToolType.SEARCH_METADATA);
        service = new PlaygroundChatService(llmClient, clientFactory, mcpServiceDAO, snapshotDAO, toolDefinitionConverter,
            snapshotToolResolver, parameterBinder, List.of(toolExecutor), permissionService, 6);

        LlmChatClient.ToolCall call = new LlmChatClient.ToolCall("call-1", "search_metadata", Map.of("keyword", "order"));
        when(llmClient.chatStreaming(anyList(), anyList(), any(), any()))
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
        when(toolExecutor.getToolType()).thenReturn(McpToolType.SEARCH_METADATA);
        service = new PlaygroundChatService(llmClient, clientFactory, mcpServiceDAO, snapshotDAO, toolDefinitionConverter,
            snapshotToolResolver, parameterBinder, List.of(toolExecutor), permissionService, 6);

        LlmChatClient.ToolCall call = new LlmChatClient.ToolCall("call-1", "search_metadata", Map.of());
        when(llmClient.chatStreaming(anyList(), anyList(), any(), any()))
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
    @DisplayName("chat: exceeding max rounds raises MS024")
    void chat_roundsExceeded() {
        when(toolExecutor.getToolType()).thenReturn(McpToolType.SEARCH_METADATA);
        service = new PlaygroundChatService(llmClient, clientFactory, mcpServiceDAO, snapshotDAO, toolDefinitionConverter,
            snapshotToolResolver, parameterBinder, List.of(toolExecutor), permissionService, 2);

        LlmChatClient.ToolCall call = new LlmChatClient.ToolCall("c", "search_metadata", Map.of());
        when(llmClient.chatStreaming(anyList(), anyList(), any(), any()))
            .thenReturn(new LlmChatClient.ChatOutcome(null, List.of(call)));
        when(snapshotToolResolver.resolve(any(), any()))
            .thenReturn(Optional.of(new SnapshotToolResolver.ResolvedTool(McpToolType.SEARCH_METADATA, null, "search_metadata")));
        when(snapshotToolResolver.buildScopeItems(any(), any())).thenReturn(List.of());

        try (MockedStatic<RequestContext> mocked = mockStatic(RequestContext.class)) {
            mocked.when(RequestContext::getUser).thenReturn(testUser());
            assertThatThrownBy(() -> service.chat(TestFixtures.TEST_MCP_SERVICE_ID, List.of(), "q"))
                .isInstanceOf(DatiException.class)
                .hasMessageContaining("maximum tool-calling rounds");
        }
    }
}
