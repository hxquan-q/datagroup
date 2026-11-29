package com.dati.semantic.domain.model;

import java.util.List;
import java.util.Map;

public record AssistantArtifacts(List<Source> sources, List<QueryResult> results, List<QueryReference> queries) {
    public static final AssistantArtifacts EMPTY = new AssistantArtifacts(List.of(), List.of(), List.of());

    public Persisted persisted() {
        return new Persisted(sources, queries);
    }

    public record Persisted(List<Source> sources, List<QueryReference> queries) {
        public AssistantArtifacts view() {
            return new AssistantArtifacts(sources, List.of(), queries);
        }
    }

    public record Source(String kind, String id, String label, String subjectId) {}
    public record QueryResult(List<String> columns, List<List<Object>> rows, boolean truncated) {}
    public record QueryReference(String id, String serviceId, Map<String, Object> arguments) {}
}
