package com.dati.semantic.domain.service;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Streaming wire-format test against a stub OpenAI-compatible server: content
 * deltas forward to the consumer and tool-call fragments reassemble.
 */
class OpenAiAssistantChatLlmClientStreamTest {

    private HttpServer server;
    private AssistantConfigService.ChatModel selected;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    private String startStub(String sseBody) throws Exception {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            byte[] body = sseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        return "http://localhost:" + server.getAddress().getPort() + "/v1";
    }

    private OpenAiAssistantChatLlmClient client(String baseUrl) {
        selected = new AssistantConfigService.ChatModel(
            new AssistantConfigService.EffectiveConfig(baseUrl, "key", "model", "test"), null);
        return new OpenAiAssistantChatLlmClient(new OpenAiAssistantModelAdapter(null));
    }

    @Test
    void forwardsBothReasoningFieldsWithoutMixingThemIntoTheAnswer() throws Exception {
        String sse = """
            data: {"choices":[{"delta":{"reasoning_content":"Checking "}}]}

            data: {"choices":[{"delta":{"reasoning":"the catalog","content":"Found it"}}]}

            data: [DONE]

            """;
        var client = client(startStub(sse));
        List<String> answer = new CopyOnWriteArrayList<>();
        List<String> reasoning = new CopyOnWriteArrayList<>();
        var result = client.chat(selected, List.of(), List.of(), Duration.ofSeconds(5), answer::add, reasoning::add);

        assertThat(reasoning).containsExactly("Checking ", "the catalog");
        assertThat(answer).containsExactly("Found it");
        assertThat(result.content()).isEqualTo("Found it");
    }

    @Test
    @DisplayName("streaming round forwards content tokens and assembles the final message")
    void streamsContent() throws Exception {
        String sse = """
            data: {"choices":[{"delta":{"content":"Hello"}}]}

            data: {"choices":[{"delta":{"content":" world"}}]}

            data: [DONE]

            """;
        OpenAiAssistantChatLlmClient client = client(startStub(sse));
        List<String> deltas = new CopyOnWriteArrayList<>();
        AssistantChatLlmClient.ChatResult result = client.chat(
            selected, List.of(Map.of("role", "user", "content", "hi")), List.of(), Duration.ofSeconds(5), deltas::add, ignored -> {});
        assertThat(deltas).containsExactly("Hello", " world");
        assertThat(result.content()).isEqualTo("Hello world");
        assertThat(result.toolCalls()).isEmpty();
    }

    @Test
    @DisplayName("streaming round reassembles tool call fragments")
    void assemblesToolCalls() throws Exception {
        String sse = """
            data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"search_metrics","arguments":"{\\"qu"}}]}}]}

            data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"ery\\":\\"fpy\\"}"}}]}}]}

            data: [DONE]

            """;
        OpenAiAssistantChatLlmClient client = client(startStub(sse));
        AtomicReference<AssistantChatLlmClient.ChatResult> ref = new AtomicReference<>();
        ref.set(client.chat(selected, List.of(Map.of("role", "user", "content", "hi")), List.of(), Duration.ofSeconds(5), ignored -> {}, ignored -> {}));
        assertThat(ref.get().toolCalls()).hasSize(1);
        assertThat(ref.get().toolCalls().get(0).name()).isEqualTo("search_metrics");
        assertThat(ref.get().toolCalls().get(0).argumentsJson()).isEqualTo("{\"query\":\"fpy\"}");
        assertThat(ref.get().toolCalls().get(0).id()).isEqualTo("c1");
    }

    @Test
    @DisplayName("streaming tool call preserves id and name when follow-up chunks emit empty strings")
    void preservesIdAndNameAcrossEmptyFollowUpChunks() throws Exception {
        String sse = """
            data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_1","function":{"name":"list_model_providers","arguments":""}}]}}]}

            data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"","function":{"name":"","arguments":"{}"}}]}}]}

            data: [DONE]

            """;
        OpenAiAssistantChatLlmClient client = client(startStub(sse));
        var result = client.chat(
            selected, List.of(Map.of("role", "user", "content", "hi")), List.of(), Duration.ofSeconds(5), ignored -> {}, ignored -> {});
        assertThat(result.toolCalls()).hasSize(1);
        assertThat(result.toolCalls().get(0).id()).isEqualTo("call_1");
        assertThat(result.toolCalls().get(0).name()).isEqualTo("list_model_providers");
        assertThat(result.toolCalls().get(0).argumentsJson()).isEqualTo("{}");
    }
}
