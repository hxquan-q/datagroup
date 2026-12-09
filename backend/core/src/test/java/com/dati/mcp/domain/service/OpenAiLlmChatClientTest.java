package com.dati.mcp.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.common.JsonUtils;
import tools.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("OpenAiLlmChatClient tests")
class OpenAiLlmChatClientTest {


    private HttpServer server;
    private final AtomicReference<String> lastRequestBody = new AtomicReference<>();
    private final AtomicReference<String> lastAuth = new AtomicReference<>();
    private volatile int statusToReturn = 200;
    private volatile String responseJson = "";

    private OpenAiLlmChatClient startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            lastRequestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            lastAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] bytes = responseJson.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(statusToReturn, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.start();
        return new OpenAiLlmChatClient(
            "http://localhost:" + server.getAddress().getPort() + "/v1", "test-key", "test-model");
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("Local models accept keyless chat and streaming requests")
    void keylessChat() throws IOException {
        startServer();
        var local = new OpenAiLlmChatClient("http://localhost:" + server.getAddress().getPort() + "/v1", null, "m");
        assertThat(local.configured()).isTrue();
        responseJson = "{\"choices\":[{\"message\":{\"content\":\"ok\"}}]}";
        assertThat(local.chat(List.of(), List.of()).content()).isEqualTo("ok");
        assertThat(lastAuth.get()).isNull();
        responseJson = "data: {\"choices\":[{\"delta\":{\"content\":\"ok\"}}]}\n\ndata: [DONE]\n\n";
        assertThat(local.chatStreaming(List.of(), List.of(), piece -> {}).content()).isEqualTo("ok");
        assertThat(lastAuth.get()).isNull();
        assertThat(new OpenAiLlmChatClient("https://api.openai.com/v1", "", "m").configured()).isFalse();
        assertThat(new OpenAiLlmChatClient("http://x", "k", "m").configured()).isTrue();
    }

    @Test
    void reportsProviderFailuresOnStreamingRequests() throws IOException {
        var client = startServer();
        statusToReturn = 429;
        responseJson = "{\"error\":{\"message\":\"rate limit\"}}";
        assertThatThrownBy(() -> client.chatStreaming(List.of(), List.of(), piece -> {}))
            .isInstanceOf(DatiException.class).hasMessageContaining("LLM request failed");
        statusToReturn = 200;
        responseJson = "data: {\"error\":{\"message\":\"provider failed\"}}\n\n";
        assertThatThrownBy(() -> client.chatStreaming(List.of(), List.of(), piece -> {}))
            .isInstanceOf(DatiException.class).hasMessageContaining("LLM request failed");
    }

    @Test
    void acceptsTheFinalContentInAMultilineEventWithAFinishReason() throws IOException {
        var client = startServer();
        responseJson = "data: {\"choices\":[\ndata: {\"delta\":{\"content\":\"last\"},\"finish_reason\":\"stop\"}]}\n\n";
        assertThat(client.chatStreaming(List.of(), List.of(), piece -> {}).content()).isEqualTo("last");
    }

    @Test
    void rejectsTruncatedStreamsAndNamedErrorEvents() throws IOException {
        var client = startServer();
        for (String body : List.of(
            "{\"error\":{\"message\":\"failed\"}}",
            "data: {invalid}\n\ndata: [DONE]\n\n",
            "data: {\"choices\":[{\"delta\":{\"content\":\"partial\"}}]}\n\n",
            "event: error\ndata: {\"message\":\"failed\"}\n\ndata: [DONE]\n\n")) {
            responseJson = body;
            assertThatThrownBy(() -> client.chatStreaming(List.of(), List.of(), piece -> {}))
                .isInstanceOf(DatiException.class).hasMessageContaining("LLM request failed");
        }
    }

    @Test
    @DisplayName("chat: sends OpenAI wire format and parses plain content reply")
    void chat_plainReply() throws IOException {
        OpenAiLlmChatClient client = startServer();
        responseJson = """
            {"choices": [{"message": {"role": "assistant", "content": "hello there"}}]}
            """;

        LlmChatClient.ChatOutcome outcome = client.chat(
            List.of(Map.of("role", "user", "content", "hi")),
            List.of(new LlmChatClient.ToolSpec("execute_sql", "Run SQL", Map.of("type", "object"))));

        assertThat(outcome.content()).isEqualTo("hello there");
        assertThat(outcome.toolCalls()).isEmpty();
        assertThat(lastAuth.get()).isEqualTo("Bearer test-key");

        JsonNode sent = readJson(lastRequestBody.get());
        assertThat(sent.path("model").asText()).isEqualTo("test-model");
        assertThat(sent.path("messages").get(0).path("content").asText()).isEqualTo("hi");
        assertThat(sent.path("tools").get(0).path("function").path("name").asText()).isEqualTo("execute_sql");
    }

    @Test
    @DisplayName("chat: parses tool calls with JSON arguments")
    void chat_toolCalls() throws IOException {
        OpenAiLlmChatClient client = startServer();
        responseJson = """
            {"choices": [{"message": {"content": null, "tool_calls": [
              {"id": "call_1", "type": "function",
               "function": {"name": "execute_sql", "arguments": "{\\"sql\\":\\"select 1\\"}"}}
            ]}}]}
            """;

        LlmChatClient.ChatOutcome outcome = client.chat(List.of(Map.of("role", "user", "content", "q")), List.of());

        assertThat(outcome.toolCalls()).hasSize(1);
        LlmChatClient.ToolCall call = outcome.toolCalls().get(0);
        assertThat(call.id()).isEqualTo("call_1");
        assertThat(call.name()).isEqualTo("execute_sql");
        assertThat(call.arguments()).containsEntry("sql", "select 1");
    }

    @Test
    @DisplayName("chat: non-200 response raises MS_LLM_REQUEST_FAILED")
    void chat_httpError() throws IOException {
        OpenAiLlmChatClient client = startServer();
        statusToReturn = 429;
        responseJson = "{\"error\": \"rate limited\"}";

        assertThatThrownBy(() -> client.chat(List.of(Map.of("role", "user", "content", "q")), List.of()))
            .isInstanceOf(DatiException.class)
            .hasMessageContaining("LLM request failed");
    }

    private JsonNode readJson(String json) {
        return JsonUtils.parseJson(json);
    }
}
