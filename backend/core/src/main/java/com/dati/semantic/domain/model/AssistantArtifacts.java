package com.dati.semantic.domain.model;

import com.dati.mcp.server.pojo.JoinCheck;
import io.swagger.v3.oas.annotations.media.Schema;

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
    /** Where a result comes from: a published metric or an ad hoc SQL query. */
    public enum QueryKind { metric, sql }

    /**
     * @param kind        stored results without a kind are metric results
     * @param rowFiltered true when the caller's data permissions narrowed the rows the query could read
     * @param evidence    present for metric results only
     * @param sqlEvidence present for SQL results only
     */
    public record QueryResult(QueryKind kind, List<String> columns, List<List<Object>> rows, boolean truncated,
                              boolean rowFiltered, @Schema(nullable = true) MetricEvidence evidence,
                              @Schema(nullable = true) SqlEvidence sqlEvidence) {
        public QueryResult {
            kind = kind == null ? QueryKind.metric : kind;
        }

        public QueryResult(List<String> columns, List<List<Object>> rows, boolean truncated, boolean rowFiltered,
                           MetricEvidence evidence) {
            this(QueryKind.metric, columns, rows, truncated, rowFiltered, evidence, null);
        }

        public QueryResult(List<String> columns, List<List<Object>> rows, boolean truncated) {
            this(columns, rows, truncated, false, null);
        }
    }

    /**
     * @param sql        the statement as submitted, without injected row-policy predicates
     * @param executedAt ISO-8601 UTC time
     * @param rowLimit   the most rows this result can hold
     */
    public record SqlEvidence(String sql, String dataSourceName, List<String> tables, String executedAt,
                              Integer rowLimit, Integer serviceVersion, JoinCheck joinCheck) {}
    public record MetricEvidence(String name, String code, Integer revision, Integer serviceVersion,
                                 String timeZone,
                                 @Schema(nullable = true, allowableValues = {"day", "week", "month"})
                                 String timeGrain, List<String> dimensions, Map<String, Object> filters) {}

    /**
     * A query that can be run again.
     *
     * @param subjectId null for SQL that read tables outside every subject, which only administrators can do
     */
    public record QueryReference(String id, QueryKind kind, String serviceId, @Schema(nullable = true) String subjectId,
                                 Map<String, Object> arguments) {
        public QueryReference {
            kind = kind == null ? QueryKind.metric : kind;
            arguments = arguments == null ? Map.of() : arguments;
        }

        public QueryReference(String id, String serviceId, String subjectId, Map<String, Object> arguments) {
            this(id, QueryKind.metric, serviceId, subjectId, arguments);
        }

        private QueryReference forClient() {
            Object metric = kind == QueryKind.metric ? arguments.get("metric") : null;
            return new QueryReference(id, kind, serviceId, subjectId, metric == null ? Map.of() : Map.of("metric", metric));
        }
    }
}
