package com.dati.semantic.domain.service;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OpenAiAssistantModelAdapterTest {

    @Test
    void streamsOnlyCompletionEventsThroughTheSharedAdapter() throws Exception {
        var request = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat/completions", exchange -> {
            try (exchange) {
                request.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                exchange.sendResponseHeaders(200, 0);
                exchange.getResponseBody().write(("""
                    : heartbeat

                    data: {"choices":[{"delta":{"content":"hello"}}]}

                    data: {"choices":[{"delta":{"content":" world"}}]}

                    data: [DONE]

                    """).getBytes(StandardCharsets.UTF_8));
            }
        });
        server.start();
        try {
            var config = mock(AssistantConfigService.class);
            when(config.resolve()).thenReturn(new AssistantConfigService.EffectiveConfig(
                "http://127.0.0.1:" + server.getAddress().getPort() + "/", "test-key", "test-model", "database"));
            AssistantModelAdapter adapter = new OpenAiAssistantModelAdapter(config);
            var events = new ArrayList<String>();
            adapter.stream(Map.of("messages", List.of()), Duration.ofSeconds(5),
                event -> events.add(event.path("choices").path(0).path("delta").path("content").asText()));
            assertThat(events).containsExactly("hello", " world");
            assertThat(request.get()).contains("\"model\":\"test-model\"", "\"stream\":true");
        } finally {
            server.stop(0);
        }
    }
}
