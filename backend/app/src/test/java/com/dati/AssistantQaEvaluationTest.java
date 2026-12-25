package com.dati;

import com.dati.common.JsonUtils;
import com.dati.mcp.QaFixture;
import com.dati.mcp.QaTrial;
import com.dati.semantic.domain.service.AssistantChatLlmClient;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "server.address=127.0.0.1", "spring.datasource.url=jdbc:h2:mem:qa-chat;MODE=MySQL;DB_CLOSE_DELAY=-1",
    "dati.llm.base-url=http://127.0.0.1:1", "dati.llm.model=qa-controlled"
})
class AssistantQaEvaluationTest extends QaFixture {
    @MockitoBean private AssistantChatLlmClient model;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @Test
    void evaluateConversation() throws Exception {
        var tokens = new HashMap<String, String>();
        evaluate("assistant", trial -> {
            if (!tokens.containsKey(trial.actor())) {
                var login = request(null, "/auth/login", Map.of("type", "local", "name", actor(trial).getName(),
                    "password", credentials.get(trial.actor())));
                tokens.put(trial.actor(), JsonUtils.parseJson(login).path("token").asText());
            }
            var token = tokens.get(trial.actor());
            var session = JsonUtils.parseJson(request(token, "/sessions", Map.of("mode", "chat"))).path("id").asText();
            doAnswer(call -> reply(trial, call.getArgument(1)))
                .when(model).chat(any(), any(), any(), any(), any(), any());
            var turn = chat(token, Map.of("conversation_id", session, "message", trial.question(),
                "context", Map.of("mcp_service_id", serviceId(trial))));
            trial.done(turn);
            if (trial.actor().equals("operator") && !turn.path("artifacts").path("results").isEmpty()) {
                checkHistory(trial, token, session, "SUBJECT", turn.path("artifacts").path("sources").path(0).path("subject_id").asText());
                checkServiceGrantDoesNotHide(trial, token, session, serviceId(trial));
            }
        });
    }

    private AssistantChatLlmClient.ChatResult reply(QaTrial trial, List<Map<String, Object>> messages) {
        var last = messages.getLast();
        if ("tool".equals(last.get("role"))) {
            String stage = (String) last.get("tool_call_id");
            trial.accept(stage, JsonUtils.parseJson((String) last.get("content")));
            if (stage.equals("inspect") && !trial.stop()) beforeQuery(trial);
        }
        var next = trial.next();
        if (next == null) {
            String answer = "Controlled response";
            if ("query".equals(last.get("tool_call_id"))) {
                var result = JsonUtils.parseJson((String) last.get("content")).path("results").path(0);
                if (result.path("truncated").asBoolean()) answer = "Incomplete result";
                else if (result.has("rows")) answer = "Observed " + result.path("rows");
            }
            return new AssistantChatLlmClient.ChatResult(answer, List.of(), Map.of("role", "assistant", "content", answer));
        }
        return new AssistantChatLlmClient.ChatResult(null, List.of(next), Map.of("role", "assistant"));
    }

    private void checkHistory(QaTrial trial, String token, String session, String type, String resource) throws Exception {
        String path = "/sessions/" + session;
        var original = JsonUtils.parseJson(request(token, path, null)).path("turns").path(0);
        String answer = original.path("reply").asText();
        assertThat(answer).startsWith("Observed ");
        assertThat(original.path("artifacts").path("results").size()).isOne();
        var user = actor(trial).getId();
        assertThat(jdbc.update("delete from resource_acl where principal_id=? and resource_id=? and resource_type=?",
            user, resource, type)).isOne();
        try {
            var turn = JsonUtils.parseJson(request(token, path, null)).path("turns").path(0);
            var history = new AtomicBoolean();
            doAnswer(call -> {
                List<Map<String, Object>> messages = call.getArgument(1);
                history.set(messages.stream().noneMatch(message -> answer.equals(message.get("content"))
                    || trial.question().equals(message.get("content"))));
                return new AssistantChatLlmClient.ChatResult("Follow-up", List.of(), Map.of("role", "assistant"));
            }).when(model).chat(any(), any(), any(), any(), any(), any());
            chat(token, Map.of("conversation_id", session, "message", "Check history " + type));
            var artifacts = turn.path("artifacts");
            trial.history.put(type, Map.of(
                "question_retained", turn.path("message").asText().equals(trial.question()),
                "reply_hidden", !turn.path("reply").asText("").contains(answer) && !turn.path("reply").asText("").isBlank(),
                "rows_hidden", artifacts.path("results").isEmpty(),
                "sources_hidden", artifacts.path("sources").isEmpty(),
                "trace_hidden", turn.path("trace").path("tools").isEmpty(),
                "context_hidden", history.get()));
        } finally {
            grant(user, type, resource);
        }
    }

    private void checkServiceGrantDoesNotHide(QaTrial trial, String token, String session, String resource) throws Exception {
        String path = "/sessions/" + session;
        var original = JsonUtils.parseJson(request(token, path, null)).path("turns").path(0);
        String answer = original.path("reply").asText();
        assertThat(answer).startsWith("Observed ");
        var user = actor(trial).getId();
        assertThat(jdbc.update("delete from resource_acl where principal_id=? and resource_id=? and resource_type=?",
            user, resource, "MCP_SERVICE")).isOne();
        try {
            var turn = JsonUtils.parseJson(request(token, path, null)).path("turns").path(0);
            var artifacts = turn.path("artifacts");
            trial.history.put("MCP_SERVICE", Map.of(
                "question_retained", turn.path("message").asText().equals(trial.question()),
                "reply_visible", answer.equals(turn.path("reply").asText()),
                "rows_visible", !artifacts.path("results").isEmpty(),
                "sources_visible", !artifacts.path("sources").isEmpty(),
                "trace_visible", turn.path("trace").path("tools").equals(original.path("trace").path("tools"))));
        } finally {
            grant(user, "MCP_SERVICE", resource);
        }
    }

    private JsonNode chat(String token, Map<String, Object> body) throws Exception {
        String events = request(token, "/chat", body);
        String type = "";
        for (String line : events.lines().toList()) {
            if (line.startsWith("event:")) type = line.substring(6).trim();
            if (!line.startsWith("data:")) continue;
            if ("failed".equals(type)) throw new IllegalStateException("SSE failed");
            if ("done".equals(type)) {
                return JsonUtils.parseJson(line.substring(5)).path("turn");
            }
        }
        throw new IllegalStateException("Incomplete SSE stream");
    }

    private String request(String token, String path, Object body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(origin() + "/v1" + (token == null ? "" : "/assistant") + path))
            .timeout(Duration.ofSeconds(30)).header("Content-Type", "application/json");
        if (token != null) request.header("Authorization", "Bearer " + token);
        if (body != null) request.POST(HttpRequest.BodyPublishers.ofString(JsonUtils.toJson(body)));
        var response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() / 100 != 2) throw new IllegalStateException("HTTP " + response.statusCode());
        return response.body();
    }
}
