package com.dati.mcp.domain.service;

import com.dati.mcp.audit.McpAuditTrail;
import com.dati.base.RequestContext;
import com.dati.datasource.domain.service.DatasourceRefreshedEvent;
import com.dati.db.analysis.SqlAnalyzer;
import com.dati.db.analysis.SqlOperationType;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.server.pojo.BatchExecution;
import com.dati.mcp.server.pojo.MetricExecution;
import com.dati.mcp.server.pojo.SqlExecution;
import com.dati.mcp.server.pojo.StatementResult;
import com.dati.mcp.server.pojo.ToolTestData;
import com.dati.permission.domain.model.RowPermissionChangedEvent;
import com.dati.semantic.domain.model.MetadataIndexRefreshedEvent;
import org.springframework.context.event.EventListener;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import com.github.benmanes.caffeine.cache.stats.CacheStats;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.event.TransactionalEventListener;

import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Three-tier in-process result cache for MCP tool executions.
 *
 * L1 stores metadata lookups, L2 separates historical and live metric results,
 * and L3 stores normalized SQL and bound-parameter results.
 *
 * Keys combine service id, active snapshot version, caller id, tool name and
 * canonical arguments: services and callers never share entries, and publishing
 * a new version makes every older entry unreachable.
 *
 * Only fully successful results whose executed SQL parses as SELECT-only are
 * stored. A result that contains a write, or whose SQL is not SELECT-only, clears
 * every SQL and metric result tier, because the written rows may back any cached
 * query. A metadata update tool clears the metadata tier, and a table settings
 * change clears the SQL and metric tiers so free-SQL blocks and time-window rules
 * apply to the next call.
 *
 * Concurrent identical calls share one in-flight execution. The loader runs on
 * the caller's thread; a caller that joins an execution whose result is not
 * cacheable (a write, a failure, or an exception) runs its own loader.
 *
 * Stale-while-revalidate: a hit older than 80% of its tier TTL is returned
 * immediately and reloaded on a background thread that carries the caller's
 * request context (its user, or its service-key mark). The reload replaces the
 * entry only if it is still the entry that was served, so a refresh never
 * restores data cleared by a write.
 */
@Slf4j
@Component
public class ToolResultCache {

    private static final int SQL_CACHE_ROW_CAP = 500;
    private static final double REFRESH_AFTER_FRACTION = 0.8;

    private static final Set<McpToolType> METADATA_TOOLS = Set.of(
        McpToolType.GET_TABLE_INFO, McpToolType.LIST_TABLES, McpToolType.SEARCH_METADATA,
        McpToolType.SEARCH_SEMANTICS, McpToolType.INSPECT_METRIC);

    private static final Set<McpToolType> SQL_TOOLS = Set.of(
        McpToolType.EXECUTE_SQL, McpToolType.EXECUTE_QUERY_BATCH, McpToolType.PARAMETERIZED_SQL);

    private static final Set<McpToolType> METADATA_WRITE_TOOLS = Set.of(
        McpToolType.UPDATE_TABLE_INFO, McpToolType.UPDATE_COLUMN_INFO, McpToolType.UPSERT_TERM);

    public record Scope(String serviceId, Integer version, String caller, String permissionScope,
                        Set<String> subjects, Set<String> datasources) {
        public Scope {
            subjects = Set.copyOf(subjects);
            datasources = Set.copyOf(datasources);
        }
    }

    private record Key(Scope scope, McpToolType type, String tool, String arguments) {}

    private record Entry(ToolTestData data, long writtenAt, int weight) {}

    private record Tier(AsyncCache<Key, Entry> cache, Duration ttl) {
    }

    private final Ticker ticker;
    private final Executor refreshExecutor;
    private final Tier metadataTier;
    private final Tier metricHotTier;
    private final Tier metricColdTier;
    private final Tier sqlTier;
    private final Set<Key> refreshing = ConcurrentHashMap.newKeySet();
    private final ObjectMapper mapper = JsonMapper.builder().build();

    public ToolResultCache() {
        this(2_000, Duration.ofMinutes(30), 2_000, Duration.ofMinutes(1), 5_000,
            Duration.ofHours(1), 64L << 20, Duration.ofMinutes(2));
    }

    @Autowired
    public ToolResultCache(
        @Value("${dati.cache.metadata.maximum-size:2000}") long metadataSize,
        @Value("${dati.cache.metadata.ttl:PT30M}") Duration metadataTtl,
        @Value("${dati.cache.metric-realtime.maximum-size:2000}") long realtimeSize,
        @Value("${dati.cache.metric-realtime.ttl:PT1M}") Duration realtimeTtl,
        @Value("${dati.cache.metric-historical.maximum-size:5000}") long historicalSize,
        @Value("${dati.cache.metric-historical.ttl:PT1H}") Duration historicalTtl,
        @Value("${dati.cache.sql.maximum-weight-bytes:67108864}") long sqlWeight,
        @Value("${dati.cache.sql.ttl:PT2M}") Duration sqlTtl
    ) {
        this(Ticker.systemTicker(), Executors.newFixedThreadPool(2, runnable -> {
            Thread thread = new Thread(runnable, "mcp-cache-refresh");
            thread.setDaemon(true);
            return thread;
        }), metadataSize, metadataTtl, realtimeSize, realtimeTtl, historicalSize, historicalTtl, sqlWeight, sqlTtl);
    }

    ToolResultCache(Ticker ticker, Executor refreshExecutor) {
        this(ticker, refreshExecutor, 2_000, Duration.ofMinutes(30), 2_000, Duration.ofMinutes(1),
            5_000, Duration.ofHours(1), 64L << 20, Duration.ofMinutes(2));
    }

    private ToolResultCache(Ticker ticker, Executor refreshExecutor, long metadataSize, Duration metadataTtl,
                            long realtimeSize, Duration realtimeTtl, long historicalSize, Duration historicalTtl,
                            long sqlWeight, Duration sqlTtl) {
        this.ticker = ticker;
        this.refreshExecutor = refreshExecutor;
        this.metadataTier = tier(metadataSize, metadataTtl);
        this.metricHotTier = tier(realtimeSize, realtimeTtl);
        this.metricColdTier = tier(historicalSize, historicalTtl);
        this.sqlTier = new Tier(Caffeine.newBuilder().maximumWeight(sqlWeight)
            .weigher((Key key, Entry entry) -> entry.weight()).expireAfterWrite(sqlTtl)
            .recordStats().ticker(ticker).buildAsync(), sqlTtl);
    }

    private Tier tier(long maxSize, Duration ttl) {
        return new Tier(Caffeine.newBuilder().maximumSize(maxSize).expireAfterWrite(ttl)
            .recordStats().ticker(ticker).buildAsync(), ttl);
    }

    @PreDestroy
    void close() {
        if (refreshExecutor instanceof ExecutorService service) service.shutdown();
    }

    public Map<String, CacheStats> stats() {
        return Map.of("metadata", metadataTier.cache().synchronous().stats(),
            "metricRealtime", metricHotTier.cache().synchronous().stats(),
            "metricHistorical", metricColdTier.cache().synchronous().stats(),
            "sql", sqlTier.cache().synchronous().stats());
    }

    @TransactionalEventListener(fallbackExecution = true)
    public void onSnapshotPublished(SnapshotPublishedEvent event) {
        evict(scope -> scope.serviceId().equals(event.serviceId())
            || !Collections.disjoint(scope.subjects(), event.subjectIds()));
    }

    @TransactionalEventListener(fallbackExecution = true)
    public void onDatasourceRefreshed(DatasourceRefreshedEvent event) {
        if (event.evictMetadataTier()) {
            evict(scope -> scope.datasources().contains(event.datasourceId()));
        } else {
            evictNonMetadata(scope -> scope.datasources().contains(event.datasourceId()));
        }
    }

    /** Row policies and user attributes decide which rows and sample values a caller sees. */
    @TransactionalEventListener(fallbackExecution = true)
    public void onRowPermissionChanged(RowPermissionChangedEvent event) {
        evict(scope -> true);
    }

    /**
     * Evicts L1 metadata entries after live metadata search index updates finish.
     * Listens synchronously (not before index writes) so concurrent callers never re-populate stale metadata.
     */
    @EventListener
    public void onMetadataIndexRefreshed(MetadataIndexRefreshedEvent event) {
        if (event == null) {
            return;
        }
        if (event.datasourceId() == null && event.subjectId() == null) {
            metadataTier.cache().synchronous().invalidateAll();
            return;
        }
        metadataTier.cache().asMap().keySet().removeIf(key ->
            (event.datasourceId() != null && key.scope().datasources().contains(event.datasourceId()))
                || (event.subjectId() != null && key.scope().subjects().contains(event.subjectId())));
    }

    private void evict(Predicate<Scope> filter) {
        for (var tier : List.of(metadataTier, metricHotTier, metricColdTier, sqlTier)) {
            tier.cache().asMap().keySet().removeIf(key -> filter.test(key.scope()));
        }
    }

    private void evictNonMetadata(Predicate<Scope> filter) {
        for (var tier : List.of(metricHotTier, metricColdTier, sqlTier)) {
            tier.cache().asMap().keySet().removeIf(key -> filter.test(key.scope()));
        }
    }

    /** Drops every cached metric result; row-grant changes make them potentially overbroad. */
    public void evictMetricResults() {
        metricHotTier.cache().asMap().clear();
        metricColdTier.cache().asMap().clear();
    }

    /**
     * Returns the cached result for this call, or runs {@code loader} and caches
     * its result when it is a fully successful read.
     */
    public ToolTestData getOrExecute(Scope scope, McpToolType type, String toolName, Map<String, Object> arguments,
                                     ZoneId metricZone, Supplier<ToolTestData> loader) {
        Tier tier = tierFor(type, arguments, metricZone);
        Key key = tier == null || scope.version() == null ? null : key(scope, type, toolName, arguments);
        if (key == null) {
            return execute(type, loader);
        }

        CompletableFuture<Entry> pending = new CompletableFuture<>();
        CompletableFuture<Entry> existing = tier.cache().getIfPresent(key);
        if (existing == null) existing = tier.cache().asMap().putIfAbsent(key, pending);
        if (existing != null) {
            Entry shared = existing.join();
            if (shared == null) {
                return execute(type, loader);
            }
            McpAuditTrail.cacheHit(tier == metadataTier ? "L1" : tier == sqlTier ? "L3" : "L2");
            refreshIfStale(tier, type, key, existing, shared, loader);
            return shared.data();
        }

        ToolTestData data = null;
        try {
            data = execute(type, loader);
            return data;
        } finally {
            // Completing with null makes Caffeine drop the entry; a throwing loader
            // leaves data null, so waiters run their own loader.
            pending.complete(cacheEntry(tier, type, data));
        }
    }

    private void refreshIfStale(Tier tier, McpToolType type, Key key, CompletableFuture<Entry> served,
                                Entry entry, Supplier<ToolTestData> loader) {
        long age = ticker.read() - entry.writtenAt();
        if (age <= tier.ttl().toNanos() * REFRESH_AFTER_FRACTION || !refreshing.add(key)) {
            return;
        }
        Map<String, Object> caller = RequestContext.snapshot();
        refreshExecutor.execute(() -> {
            RequestContext.restore(caller);
            try {
                ToolTestData refreshed = execute(type, loader);
                Entry replacement = cacheEntry(tier, type, refreshed);
                if (replacement != null) {
                    tier.cache().asMap().replace(key, served,
                        CompletableFuture.completedFuture(replacement));
                } else {
                    tier.cache().asMap().remove(key, served);
                }
            } catch (RuntimeException e) {
                log.debug("Background cache refresh failed for tool {}", key.tool(), e);
            } finally {
                RequestContext.clear();
                refreshing.remove(key);
            }
        });
    }

    private Entry cacheEntry(Tier tier, McpToolType type, ToolTestData data) {
        if (!isCacheable(type, data)) return null;
        try {
            int weight = tier == sqlTier ? Math.max(1, mapper.writeValueAsBytes(data).length) : 1;
            return new Entry(data, ticker.read(), weight);
        } catch (Exception e) {
            return null;
        }
    }

    Key key(Scope scope, McpToolType type, String toolName, Map<String, Object> arguments) {
        try {
            var normalized = new TreeMap<>(arguments);
            if (type == McpToolType.EXECUTE_SQL && normalized.get("sql") instanceof String sql) {
                normalized.put("sql", normalizeSql(sql));
            } else if (type == McpToolType.EXECUTE_QUERY_BATCH && normalized.get("statements") instanceof List<?> list) {
                normalized.put("statements", list.stream().map(item ->
                    item instanceof String sql ? normalizeSql(sql) : item).toList());
            }
            byte[] encoded = mapper.writeValueAsBytes(canonicalize(normalized));
            return new Key(scope, type, toolName, HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(encoded)));
        } catch (Exception e) {
            return null;
        }
    }

    private String normalizeSql(String sql) {
        var statements = SqlAnalyzer.parse(sql).statements();
        return statements.isEmpty() ? sql : String.join("; ", statements.stream().map(Object::toString).toList());
    }

    private ToolTestData execute(McpToolType type, Supplier<ToolTestData> loader) {
        ToolTestData data = loader.get();
        if (METADATA_WRITE_TOOLS.contains(type)) {
            metadataTier.cache().synchronous().invalidateAll();
        }
        if (containsWrite(data)) {
            invalidateResults();
        }
        return data;
    }

    private Tier tierFor(McpToolType type, Map<String, Object> arguments, ZoneId metricZone) {
        if (METADATA_TOOLS.contains(type)) {
            return metadataTier;
        }
        if (type == McpToolType.QUERY_METRIC) {
            return isHistorical(arguments, metricZone, Instant.now()) ? metricColdTier : metricHotTier;
        }
        if (SQL_TOOLS.contains(type)) {
            return sqlTier;
        }
        return null;
    }

    private boolean isCacheable(McpToolType type, ToolTestData data) {
        if (data == null) {
            return false;
        }
        if (type == McpToolType.QUERY_METRIC && data instanceof MetricExecution metric && metric.execution() != null) {
            // A clock-dependent metric can change meaning while its request arguments remain the same.
            var used = metric.execution().usedParameters();
            if (used != null && (used.containsKey("_date") || used.containsKey("_now"))) return false;
        }
        List<StatementResult> statements = statementsOf(data);
        if (statements == null) {
            return !SQL_TOOLS.contains(type) && type != McpToolType.QUERY_METRIC;
        }
        for (StatementResult statement : statements) {
            if (!(statement instanceof StatementResult.SelectResult) || !statement.success()) {
                return false;
            }
        }
        if (!executedSqlOf(data).stream().allMatch(ToolResultCache::isSelectOnly)) {
            return false;
        }
        boolean rowCapped = type == McpToolType.EXECUTE_SQL || type == McpToolType.EXECUTE_QUERY_BATCH;
        return !rowCapped || countRows(statements) < SQL_CACHE_ROW_CAP;
    }

    private boolean containsWrite(ToolTestData data) {
        List<StatementResult> statements = statementsOf(data);
        if (statements == null) {
            return false;
        }
        return statements.stream().anyMatch(StatementResult.WriteResult.class::isInstance)
            || !executedSqlOf(data).stream().allMatch(ToolResultCache::isSelectOnly);
    }

    /** Clears the SQL and metric result tiers. */
    public void invalidateResults() {
        sqlTier.cache().synchronous().invalidateAll();
        metricHotTier.cache().synchronous().invalidateAll();
        metricColdTier.cache().synchronous().invalidateAll();
    }

    private static boolean isSelectOnly(String sql) {
        List<SqlOperationType> types = SqlAnalyzer.analyze(sql).statementTypes();
        return !types.isEmpty() && types.stream().allMatch(SqlOperationType.SELECT::equals);
    }

    /** SQL text that produced the statements of SQL-backed tool data. */
    private List<String> executedSqlOf(ToolTestData data) {
        if (data instanceof SqlExecution execution) {
            return List.of(execution.executedSql() == null ? "" : execution.executedSql());
        }
        if (data instanceof MetricExecution metric) {
            return metric.execution() == null ? List.of("") : executedSqlOf(metric.execution());
        }
        if (data instanceof BatchExecution batch) {
            ArrayList<String> all = new ArrayList<>();
            for (BatchExecution.StepResult step : batch.steps()) {
                all.add(step.sql() == null ? "" : step.sql());
            }
            return all;
        }
        return List.of();
    }

    /**
     * Flattens the statement results of SQL-backed tool data. Returns null for
     * data that carries no statements, and a list holding a failed placeholder
     * for a batch step that never produced an execution.
     */
    private List<StatementResult> statementsOf(ToolTestData data) {
        if (data instanceof SqlExecution execution) {
            return execution.results() == null ? List.of() : execution.results();
        }
        if (data instanceof MetricExecution metric) {
            return metric.execution() == null ? List.of(StatementResult.selectFailure(null))
                : statementsOf(metric.execution());
        }
        if (data instanceof BatchExecution batch) {
            ArrayList<StatementResult> all = new ArrayList<>();
            for (BatchExecution.StepResult step : batch.steps()) {
                if (!step.success() || step.execution() == null) {
                    all.add(StatementResult.selectFailure(step.error()));
                } else {
                    all.addAll(statementsOf(step.execution()));
                }
            }
            return all;
        }
        return null;
    }

    private int countRows(List<StatementResult> statements) {
        int total = 0;
        for (StatementResult statement : statements) {
            if (statement instanceof StatementResult.SelectResult select && select.rows() != null) {
                total += select.rows().size();
            }
        }
        return total;
    }

    static boolean isHistorical(Map<String, Object> arguments, ZoneId zone, Instant now) {
        Object nested = arguments.get("arguments");
        Object end = nested instanceof Map<?, ?> filters ? filters.get("end_time") : null;
        if (!(end instanceof String text) || text.isBlank()) {
            return false;
        }
        try {
            return endInstant(text.trim().replace(' ', 'T'), zone).isBefore(now);
        } catch (Exception e) {
            return false;
        }
    }

    private static Instant endInstant(String text, ZoneId zone) {
        try {
            return OffsetDateTime.parse(text).toInstant();
        } catch (java.time.format.DateTimeParseException ignored) {
            return (text.contains("T") ? LocalDateTime.parse(text) : LocalDate.parse(text).atStartOfDay())
                .atZone(zone).toInstant();
        }
    }

    @SuppressWarnings("unchecked")
    private Object canonicalize(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> sorted = new TreeMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                sorted.put(String.valueOf(entry.getKey()), canonicalize(entry.getValue()));
            }
            return sorted;
        }
        if (value instanceof List<?> list) {
            return list.stream().map(this::canonicalize).toList();
        }
        return value;
    }
}
