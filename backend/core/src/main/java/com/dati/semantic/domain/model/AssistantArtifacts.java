package com.dati.semantic.domain.model;

import java.util.List;
import java.util.Map;

public record AssistantArtifacts(List<Source> sources, List<QueryResult> results, List<QueryReference> queries) {
    public static final AssistantArtifacts EMPTY = new AssistantArtifacts(List.of(), List.of(), List.of());

    public AssistantArtifacts {
        sources = sources == null ? List.of() : sources;
        results = results == null ? List.of() : results;
        queries = queries == null ? List.of() : queries;
    }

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
        public Persisted {
            sources = sources == null ? List.of() : sources;
            results = results == null ? List.of() : results;
            queries = queries == null ? List.of() : queries;
            trace = trace == null ? AssistantTrace.EMPTY : trace;
        }

        public AssistantArtifacts view() {
            return new AssistantArtifacts(sources, results, queries).forClient();
        }
    }

    public record Source(String kind, String id, String label, String subjectId) {}
    public record QueryResult(List<String> columns, List<List<Object>> rows, boolean truncated, MetricEvidence evidence) {
        public QueryResult(List<String> columns, List<List<Object>> rows, boolean truncated) {
            this(columns, rows, truncated, null);
        }
    }
    public record MetricEvidence(String name, String code, Integer revision, Integer serviceVersion,
                                 String timeZone, List<String> dimensions, Map<String, Object> filters) {}
    public record QueryReference(String id, String serviceId, String subjectId, Map<String, Object> arguments) {
        private QueryReference forClient() {
            return new QueryReference(id, serviceId, subjectId, Map.of("metric", arguments.get("metric")));
        }
    }
}
