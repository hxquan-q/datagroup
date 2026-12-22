package com.dati.semantic.domain.model;

import java.util.List;
import java.util.Map;
import java.util.Set;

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
        return persisted(trace, ReadScope.EMPTY);
    }

    public Persisted persisted(AssistantTrace trace, ReadScope readScope) {
        return new Persisted(sources, results, queries, trace, readScope);
    }

    public AssistantArtifacts forClient() {
        return new AssistantArtifacts(sources, results, queries.stream().map(QueryReference::forClient).toList());
    }

    public record Persisted(List<Source> sources, List<QueryResult> results,
                            List<QueryReference> queries, AssistantTrace trace, ReadScope readScope) {
        public Persisted {
            sources = sources == null ? List.of() : sources;
            results = results == null ? List.of() : results;
            queries = queries == null ? List.of() : queries;
            trace = trace == null ? AssistantTrace.EMPTY : trace;
            readScope = readScope == null ? ReadScope.EMPTY : readScope;
        }

        public AssistantArtifacts view() {
            return new AssistantArtifacts(sources, results, queries).forClient();
        }
    }

    /**
     * Services and subjects whose content could inform a persisted answer. {@code editServiceIds} names
     * services whose internal chat feedback the answer relied on, so viewing it requires service EDIT.
     */
    public record ReadScope(Set<String> serviceIds, Set<String> subjectIds, Set<String> editServiceIds) {
        public static final ReadScope EMPTY = new ReadScope(Set.of(), Set.of(), Set.of());

        public ReadScope(Set<String> serviceIds, Set<String> subjectIds) {
            this(serviceIds, subjectIds, Set.of());
        }

        public ReadScope {
            serviceIds = serviceIds == null ? Set.of() : Set.copyOf(serviceIds);
            subjectIds = subjectIds == null ? Set.of() : Set.copyOf(subjectIds);
            editServiceIds = editServiceIds == null ? Set.of() : Set.copyOf(editServiceIds);
        }
    }

    public record Source(String kind, String id, String label, String subjectId) {}
    /** @param rowFiltered true when the caller's data permissions narrowed the rows the query could read */
    public record QueryResult(List<String> columns, List<List<Object>> rows, boolean truncated, boolean rowFiltered,
                              MetricEvidence evidence) {
        public QueryResult(List<String> columns, List<List<Object>> rows, boolean truncated) {
            this(columns, rows, truncated, false, null);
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
