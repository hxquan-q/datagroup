package com.dati.semantic.domain.model;

import java.util.List;
import java.util.Map;

public record AssistantArtifacts(List<Source> sources, List<QueryResult> results, List<QueryReference> queries) {
    public static final AssistantArtifacts EMPTY = new AssistantArtifacts(List.of(), List.of(), List.of());

    public Persisted persisted() {
        return persisted(AssistantTrace.EMPTY);
    }

    public Persisted persisted(AssistantTrace trace) {
        return new Persisted(sources, results, queries, trace);
    }

    public AssistantArtifacts forClient() {
        return new AssistantArtifacts(sources, results, queries.stream().map(QueryReference::forClient).toList());
    }

    public record Persisted(List<Source> sources, List<QueryResult> results,
                            List<QueryReference> queries, AssistantTrace trace) {
        public AssistantArtifacts view() {
            return new AssistantArtifacts(sources, results, queries).forClient();
        }
    }

    public record Source(String kind, String id, String label, String subjectId) {}
    public record QueryResult(List<String> columns, List<List<Object>> rows, boolean truncated) {}
    public record QueryReference(String id, String serviceId, Map<String, Object> arguments) {
        private QueryReference forClient() {
            return new QueryReference(id, serviceId, Map.of("metric", arguments.get("metric")));
        }
    }
}
