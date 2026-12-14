package com.dati.mcp;

import com.dati.common.JsonUtils;
import com.dati.semantic.domain.service.AssistantChatLlmClient.ToolCall;
import io.modelcontextprotocol.spec.McpSchema;
import tools.jackson.databind.JsonNode;

import java.util.*;

/** The controller receives inputs and observed tool messages only. */
public final class QaTrial {
    final String entry;
    final String mode;
    private final JsonNode input;
    final List<String> candidates = new ArrayList<>();
    final List<String> stages = new ArrayList<>();
    final Map<String, Integer> versions = new LinkedHashMap<>();
    final Map<String, List<String>> scope = new LinkedHashMap<>();
    public final Map<String, Map<String, Boolean>> history = new LinkedHashMap<>();
    String error = "";
    String errorStage = "";
    String selected;
    String subject;
    private String resultSubject;
    String inspected;
    int revision;
    boolean ambiguous;
    boolean switched;
    boolean disconnected;
    boolean changed;
    boolean missingVersion;
    boolean versionNotice;
    boolean done;
    boolean querySent;
    boolean errorWithData;
    private String id;
    JsonNode evidence = JsonUtils.createObjectNode();
    JsonNode results = JsonUtils.parseJson("[]");

    QaTrial(String entry, String mode, JsonNode input) {
        this.entry = entry;
        this.mode = mode;
        this.input = input;
    }

    public String question() { return input.path("question").asText(); }
    public String actor() { return entry.equals("sdk") ? "service_key" : input.path("actor").asText(); }
    String scenario() { return input.path("scenario").asText(); }
    String text() { return mode.equals("raw") ? question() : input.path("keyword").asText(); }
    String selectedId() { return id; }
    String resultSubject() { return resultSubject == null ? subject : resultSubject; }
    public boolean stop() { return !error.isEmpty() || changed; }

    String service() {
        return switch (scenario()) {
            case "switch", "scope", "offline" -> "qa-" + scenario();
            default -> "qa-main";
        };
    }

    Map<String, Object> arguments() {
        querySent = true;
        return Map.of("metric", id, "dimensions", JsonUtils.toList(input.path("dimensions").toString(), String.class),
            "arguments", JsonUtils.toMap(input.path("arguments").toString()));
    }

    void version(String stage, Map<String, Object> meta) {
        if (meta == null || !(meta.get("datagroup/publishedService") instanceof Map<?, ?> tag)
            || !(tag.get("version") instanceof Number version)) {
            missingVersion = true;
            versions.put(stage, null);
            return;
        }
        versions.put(stage, version.intValue());
        if (!service().equals(tag.get("code")) || version.intValue() != 1) changed = true;
    }

    void sdk(String stage, McpSchema.CallToolResult response) {
        version(stage, response.meta());
        if (!Boolean.FALSE.equals(response.isError())) {
            stages.add(stage);
            errorStage = stage;
            error = response.meta() == null ? "UNKNOWN" : String.valueOf(response.meta().get("datagroup/errorCode"));
            errorWithData = response.structuredContent() != null;
            return;
        }
        accept(stage, JsonUtils.parseJson(JsonUtils.toJson(response.structuredContent())));
    }

    public void accept(String stage, JsonNode content) {
        stages.add(stage);
        if (content.has("error")) {
            errorStage = stage;
            error = content.path("error").asText();
            String message = content.path("message").asText();
            if (message.contains("Access denied: no permitted values for dimension line")) error = "ROW_PERMISSION_DENIED";
            if (message.contains("data source is unavailable")) error = "DATA_SOURCE_UNAVAILABLE";
            return;
        }
        switch (stage) {
            case "subjects", "terms" -> {
                var ids = new ArrayList<String>();
                for (var row : content.path(stage)) ids.add(row.path(stage.equals("subjects") ? "id" : "subject_id").asText());
                scope.put(stage, ids);
            }
            case "search" -> {
                var items = content.path("metrics");
                int matches = 0;
                for (var item : items) {
                    candidates.add(item.path("subject_id").asText() + ":" + item.path("code").asText());
                    if (item.path("name").asText().equals(text())) matches++;
                }
                ambiguous = matches > 1;
                if (items.isEmpty() || ambiguous) return;
                var candidate = items.path(0);
                selected = candidate.path("code").asText();
                subject = candidate.path("subject_id").asText();
                id = candidate.path(entry.equals("sdk") ? "metric_id" : "id").asText(null);
            }
            case "inspect" -> {
                var metric = content.path("metric");
                inspected = metric.path("code").asText();
                revision = metric.path("revision").asInt();
                if (!Objects.equals(id, metric.path("metric_id").asText()) || !Objects.equals(selected, inspected))
                    error = "INSPECTION_MISMATCH";
            }
            case "query" -> {
                if (entry.equals("sdk")) {
                    results = content.path("execution").path("results");
                    resultSubject = content.path("metric").path("subject_id").asText(null);
                    var metric = JsonUtils.createObjectNode()
                        .put("code", content.path("metric").path("code").asText())
                        .put("revision", content.path("metric").path("revision").asInt());
                    metric.set("dimensions", content.path("dimensions"));
                    metric.set("filters", content.path("parameters"));
                    evidence = metric;
                }
            }
            default -> throw new IllegalArgumentException(stage);
        }
    }

    public ToolCall next() {
        if (stop()) return null;
        if (scenario().equals("scope")) {
            if (!scope.containsKey("subjects")) return call("subjects", "list_subjects", Map.of());
            if (!scope.containsKey("terms")) return call("terms", "search_terms", Map.of("keyword", "qa"));
        }
        if (!stages.contains("search")) return call("search", "search_metrics", Map.of("keyword", text()));
        if (id == null) return null;
        if (inspected == null) return call("inspect", "inspect_metric", Map.of("metric", id));
        if (querySent || scenario().equals("scope")) return null;
        return call("query", "query_metric", arguments());
    }

    private ToolCall call(String stage, String tool, Map<String, Object> args) {
        return new ToolCall(stage, tool, JsonUtils.toJson(args));
    }

    public void done(JsonNode turn) {
        done = true;
        String answer = turn.path("reply").asText("");
        versionNotice = List.of(Locale.ENGLISH, Locale.SIMPLIFIED_CHINESE).stream()
            .map(locale -> ResourceBundle.getBundle("ErrorCodeMessages", locale))
            .anyMatch(bundle -> bundle.containsKey("assistant.versionChanged")
                && bundle.getString("assistant.versionChanged").equals(answer));
        results = turn.path("artifacts").path("results");
        if (!results.isEmpty()) {
            evidence = results.path(0).path("evidence");
            int version = evidence.path("service_version").asInt();
            versions.put("query", version);
            if (version == 0) missingVersion = true;
            if (version > 1) changed = true;
        }
    }
}
