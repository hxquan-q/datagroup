package com.dati.mcp.domain.service;

import com.dati.common.template.PreparedSql.ParameterUse;
import com.dati.datasource.domain.service.DatasourceRefreshedEvent;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.server.pojo.BatchExecution;
import com.dati.mcp.server.pojo.MetricExecution;
import com.dati.mcp.server.pojo.SqlExecution;
import com.dati.mcp.server.pojo.StatementResult;
import com.dati.mcp.server.pojo.TableListData;
import com.dati.mcp.server.pojo.ToolTestData;
import com.dati.semantic.domain.model.MetadataIndexRefreshedEvent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class ToolResultCacheTest {

    private static final Map<String, Object> SQL_ARGS = Map.of("data_source_id", "ds1", "sql", "select 1");

    private final AtomicLong now = new AtomicLong();
    private final ToolResultCache cache = new ToolResultCache(now::get, Runnable::run);

    @Test
    void historicalMetricEndsBeforeNowRatherThanBeforeToday() {
        var current = java.time.Instant.parse("2026-01-01T12:00:00Z");
        assertTrue(ToolResultCache.isHistorical(Map.of("arguments", Map.of(
            "end_time", "2026-01-01T11:59:59Z")), java.time.ZoneOffset.UTC, current));
        assertFalse(ToolResultCache.isHistorical(Map.of("arguments", Map.of(
            "end_time", "2026-01-01T12:00:00Z")), java.time.ZoneOffset.UTC, current));
        assertFalse(ToolResultCache.isHistorical(Map.of(), java.time.ZoneOffset.UTC, current));
    }

    @Test
    void metricResultsExpireAtDifferentTtls() {
        var historical = Map.<String, Object>of("metric", "m1", "arguments", Map.of("end_time", "2020-01-01"));
        var realtime = Map.<String, Object>of("metric", "m1");
        var old = new com.dati.mcp.server.pojo.MetricExecution(null, Map.of(), List.of(), (SqlExecution) select(1));
        var fresh = new com.dati.mcp.server.pojo.MetricExecution(null, Map.of(), List.of(), (SqlExecution) select(2));
        run("svc", "u1", McpToolType.QUERY_METRIC, historical, () -> old);
        run("svc", "u1", McpToolType.QUERY_METRIC, realtime, () -> old);
        advanceSeconds(61);
        assertSame(old, run("svc", "u1", McpToolType.QUERY_METRIC, historical, () -> fresh));
        assertSame(fresh, run("svc", "u1", McpToolType.QUERY_METRIC, realtime, () -> fresh));
        advanceSeconds(3540);
        assertSame(fresh, run("svc", "u1", McpToolType.QUERY_METRIC, historical, () -> fresh));
        assertEquals(1, cache.stats().get("metricHistorical").hitCount());
        assertEquals(2, cache.stats().get("metricHistorical").missCount());
    }

    @ParameterizedTest
    @ValueSource(strings = {"_date", "_now"})
    void clockDependentMetricResultsAreNotReused(String clockInput) {
        var args = Map.<String, Object>of("metric", "clock_metric", "arguments", Map.of("end_time", "2020-01-01"));
        var calls = new AtomicInteger();
        Supplier<ToolTestData> read = () -> new MetricExecution(null, Map.of(), List.of(),
            new SqlExecution("select 1", List.of(StatementResult.select(
                List.of("value"), List.of(List.of(calls.incrementAndGet())), false)), null,
                Map.of(clockInput, ParameterUse.VALUE)));
        var earlier = run("svc", "u1", McpToolType.QUERY_METRIC, args, read);
        var later = run("svc", "u1", McpToolType.QUERY_METRIC, args, read);
        assertNotSame(earlier, later);
        assertEquals(2, calls.get());
        assertEquals(0, cache.stats().get("metricHistorical").hitCount());
    }

    @Test
    void sqlNormalizationCannotCrossDataSourceOrPermissionScope() {
        var first = new ToolResultCache.Scope("svc", 1, "alice", "scope-a", Set.of("sub"), Set.of("ds1"));
        var otherScope = new ToolResultCache.Scope("svc", 1, "alice", "scope-b", Set.of("sub"), Set.of("ds1"));
        var otherSource = new ToolResultCache.Scope("svc", 1, "alice", "scope-a", Set.of("sub"), Set.of("ds2"));
        assertSame(selectResult(first, SQL_ARGS, 1),
            selectResult(first, Map.of("data_source_id", "ds1", "sql", "select   1"), 2));
        assertNotSame(selectResult(first, SQL_ARGS, 1), selectResult(otherScope, SQL_ARGS, 2));
        assertNotSame(selectResult(first, SQL_ARGS, 1), selectResult(otherSource, SQL_ARGS, 2));
    }

    @Test
    void eventsEvictOnlyMatchingScopes() {
        var first = new ToolResultCache.Scope("svc1", 1, "alice", "scope-a", Set.of("sub1"), Set.of("ds1"));
        var sameSubject = new ToolResultCache.Scope("svc2", 1, "alice", "scope-a", Set.of("sub1"), Set.of("ds2"));
        var unrelated = new ToolResultCache.Scope("svc3", 1, "alice", "scope-a", Set.of("sub2"), Set.of("ds3"));
        var original = selectResult(first, SQL_ARGS, 1);
        var originalSubject = selectResult(sameSubject, SQL_ARGS, 1);
        var originalUnrelated = selectResult(unrelated, SQL_ARGS, 1);
        cache.onSnapshotPublished(new SnapshotPublishedEvent("svc1", "old-version", 2, Set.of("sub1")));
        assertNotSame(original, selectResult(first, SQL_ARGS, 2));
        assertNotSame(originalSubject, selectResult(sameSubject, SQL_ARGS, 2));
        assertSame(originalUnrelated, selectResult(unrelated, SQL_ARGS, 2));
        var second = selectResult(first, SQL_ARGS, 2);
        cache.onDatasourceRefreshed(new com.dati.datasource.domain.service.DatasourceRefreshedEvent("ds1"));
        assertNotSame(second, selectResult(first, SQL_ARGS, 3));
        assertSame(originalUnrelated, selectResult(unrelated, SQL_ARGS, 3));
    }

    @Test
    @DisplayName("Non-metadata refresh evicts SQL and metric tiers but keeps metadata until the index refresh event")
    void nonMetadataRefreshKeepsMetadataTierUntilIndexRefreshed() {
        var scope = new ToolResultCache.Scope("svc1", 1, "alice", "scope-a", Set.of(), Set.of("ds1"));
        AtomicInteger metadataLoads = new AtomicInteger();
        AtomicInteger sqlLoads = new AtomicInteger();
        AtomicInteger hotLoads = new AtomicInteger();
        AtomicInteger coldLoads = new AtomicInteger();
        ToolTestData metadata = new TableListData(List.of(), List.of());
        ToolTestData sql = select(1);
        ToolTestData hot = new MetricExecution(null, Map.of(), List.of(), (SqlExecution) select(1));
        ToolTestData cold = new MetricExecution(null, Map.of(), List.of(), (SqlExecution) select(2));
        Map<String, Object> metadataArgs = Map.of("keywords", List.of("status"));
        Map<String, Object> hotArgs = Map.of("metric", "m1");
        Map<String, Object> coldArgs = Map.of("metric", "m1", "arguments", Map.of("end_time", "2020-01-01"));

        assertSame(metadata, cache.getOrExecute(scope, McpToolType.LIST_TABLES, "list_tables", metadataArgs,
            java.time.ZoneOffset.UTC, counting(metadataLoads, metadata)));
        assertSame(sql, cache.getOrExecute(scope, McpToolType.EXECUTE_SQL, "execute_sql", SQL_ARGS,
            java.time.ZoneOffset.UTC, counting(sqlLoads, sql)));
        assertSame(hot, cache.getOrExecute(scope, McpToolType.QUERY_METRIC, "query_metric", hotArgs,
            java.time.ZoneOffset.UTC, counting(hotLoads, hot)));
        assertSame(cold, cache.getOrExecute(scope, McpToolType.QUERY_METRIC, "query_metric", coldArgs,
            java.time.ZoneOffset.UTC, counting(coldLoads, cold)));

        cache.onDatasourceRefreshed(DatasourceRefreshedEvent.nonMetadataOnly("ds1"));

        assertSame(metadata, cache.getOrExecute(scope, McpToolType.LIST_TABLES, "list_tables", metadataArgs,
            java.time.ZoneOffset.UTC, counting(metadataLoads, metadata)));
        assertEquals(1, metadataLoads.get());
        assertSame(sql, cache.getOrExecute(scope, McpToolType.EXECUTE_SQL, "execute_sql", SQL_ARGS,
            java.time.ZoneOffset.UTC, counting(sqlLoads, sql)));
        assertEquals(2, sqlLoads.get());
        assertSame(hot, cache.getOrExecute(scope, McpToolType.QUERY_METRIC, "query_metric", hotArgs,
            java.time.ZoneOffset.UTC, counting(hotLoads, hot)));
        assertEquals(2, hotLoads.get());
        assertSame(cold, cache.getOrExecute(scope, McpToolType.QUERY_METRIC, "query_metric", coldArgs,
            java.time.ZoneOffset.UTC, counting(coldLoads, cold)));
        assertEquals(2, coldLoads.get());

        cache.onMetadataIndexRefreshed(MetadataIndexRefreshedEvent.forDatasource("ds1"));

        assertSame(metadata, cache.getOrExecute(scope, McpToolType.LIST_TABLES, "list_tables", metadataArgs,
            java.time.ZoneOffset.UTC, counting(metadataLoads, metadata)));
        assertEquals(2, metadataLoads.get());
        assertSame(sql, cache.getOrExecute(scope, McpToolType.EXECUTE_SQL, "execute_sql", SQL_ARGS,
            java.time.ZoneOffset.UTC, counting(sqlLoads, sql)));
        assertEquals(2, sqlLoads.get());
    }

    @Test
    @DisplayName("Row permission changes evict every cached result")
    void rowPermissionChangeEvictsEverything() {
        var first = new ToolResultCache.Scope("svc1", 1, "alice", "scope-a", Set.of("sub1"), Set.of("ds1"));
        var other = new ToolResultCache.Scope("svc2", 1, "bob", "scope-b", Set.of("sub2"), Set.of("ds2"));
        var original = selectResult(first, SQL_ARGS, 1);
        var originalOther = selectResult(other, SQL_ARGS, 1);

        cache.onRowPermissionChanged(new com.dati.permission.domain.model.RowPermissionChangedEvent());

        assertNotSame(original, selectResult(first, SQL_ARGS, 2));
        assertNotSame(originalOther, selectResult(other, SQL_ARGS, 2));
    }

    private ToolTestData selectResult(ToolResultCache.Scope scope, Map<String, Object> arguments, int value) {
        return cache.getOrExecute(scope, McpToolType.EXECUTE_SQL, "execute_sql", arguments,
            java.time.ZoneOffset.UTC, () -> select(value));
    }

    @Test
    @DisplayName("Cache key is independent of argument ordering")
    void keyIsOrderIndependent() {
        var scope = scope("svc", 3, "u1");
        assertEquals(cache.key(scope, McpToolType.QUERY_METRIC, "query_metric", orderedMap()),
            cache.key(scope, McpToolType.QUERY_METRIC, "query_metric", reversedMap()));
    }

    @Test
    @DisplayName("Cache key changes with service, snapshot version and caller")
    void keyIsolatesServiceVersionAndCaller() {
        var base = cache.key(scope("svc-a", 1, "u1"), McpToolType.EXECUTE_SQL, "execute_sql", SQL_ARGS);
        assertNotEquals(base, cache.key(scope("svc-b", 1, "u1"), McpToolType.EXECUTE_SQL, "execute_sql", SQL_ARGS));
        assertNotEquals(base, cache.key(scope("svc-a", 2, "u1"), McpToolType.EXECUTE_SQL, "execute_sql", SQL_ARGS));
        assertNotEquals(base, cache.key(scope("svc-a", 1, "u2"), McpToolType.EXECUTE_SQL, "execute_sql", SQL_ARGS));
    }

    @Test
    @DisplayName("Services sharing a version number and SQL do not share results")
    void servicesDoNotShareResults() {
        ToolTestData a = select(1);
        ToolTestData b = select(2);
        assertSame(a, run("svc-a", "u1", McpToolType.EXECUTE_SQL, SQL_ARGS, () -> a));
        assertSame(b, run("svc-b", "u1", McpToolType.EXECUTE_SQL, SQL_ARGS, () -> b));
    }

    @Test
    @DisplayName("Small successful SELECT results are served from cache")
    void smallSelectCached() {
        AtomicInteger calls = new AtomicInteger();
        ToolTestData data = select(1);
        run("svc", "u1", McpToolType.EXECUTE_SQL, SQL_ARGS, counting(calls, data));
        assertSame(data, run("svc", "u1", McpToolType.EXECUTE_SQL, SQL_ARGS, counting(calls, data)));
        assertEquals(1, calls.get());
    }

    @Test
    @DisplayName("SQL results at or above the row cap are not cached")
    void sqlRowCap() {
        AtomicInteger calls = new AtomicInteger();
        ToolTestData big = new SqlExecution("select 1", List.of(StatementResult.select(
            List.of("c"), Collections.nCopies(500, List.<Object>of(1)), false)), null);
        run("svc", "u1", McpToolType.EXECUTE_SQL, SQL_ARGS, counting(calls, big));
        run("svc", "u1", McpToolType.EXECUTE_SQL, SQL_ARGS, counting(calls, big));
        assertEquals(2, calls.get());
    }

    @Test
    @DisplayName("Write results are never cached, so a repeated write executes again")
    void writesNotCached() {
        AtomicInteger calls = new AtomicInteger();
        Map<String, Object> args = Map.of("data_source_id", "ds1", "sql", "insert into t values (1)");
        ToolTestData write = new SqlExecution("insert", List.of(StatementResult.write(1)), null);
        run("svc", "u1", McpToolType.EXECUTE_SQL, args, counting(calls, write));
        run("svc", "u1", McpToolType.EXECUTE_SQL, args, counting(calls, write));
        assertEquals(2, calls.get());
    }

    @Test
    @DisplayName("A write clears cached SQL results so the next read sees fresh data")
    void writeInvalidatesSqlResults() {
        AtomicInteger calls = new AtomicInteger();
        run("svc", "u1", McpToolType.EXECUTE_SQL, SQL_ARGS, counting(calls, select(1)));
        run("svc", "u1", McpToolType.EXECUTE_SQL, Map.of("sql", "update t set c = 2"),
            () -> new SqlExecution("update", List.of(StatementResult.write(1)), null));
        ToolTestData fresh = select(2);
        assertSame(fresh, run("svc", "u1", McpToolType.EXECUTE_SQL, SQL_ARGS, counting(calls, fresh)));
        assertEquals(2, calls.get());
    }

    @Test
    @DisplayName("A write that returns rows is not cached and clears cached reads")
    void rowReturningWriteNotCached() {
        AtomicInteger calls = new AtomicInteger();
        run("svc", "u1", McpToolType.EXECUTE_SQL, SQL_ARGS, counting(calls, select(1)));

        Map<String, Object> args = Map.of("sql", "insert into t (c) values (1) returning id");
        ToolTestData returning = new SqlExecution("insert into t (c) values (1) returning id",
            List.of(StatementResult.select(List.of("id"), List.of(List.<Object>of(7)), false)), null);
        AtomicInteger writes = new AtomicInteger();
        run("svc", "u1", McpToolType.EXECUTE_SQL, args, counting(writes, returning));
        run("svc", "u1", McpToolType.EXECUTE_SQL, args, counting(writes, returning));
        assertEquals(2, writes.get());

        run("svc", "u1", McpToolType.EXECUTE_SQL, SQL_ARGS, counting(calls, select(2)));
        assertEquals(2, calls.get());
    }

    @Test
    @DisplayName("Clearing result tiers forces SQL and metric calls to execute again")
    void invalidateResultsClearsSqlTier() {
        AtomicInteger calls = new AtomicInteger();
        run("svc", "u1", McpToolType.EXECUTE_SQL, SQL_ARGS, counting(calls, select(1)));
        cache.invalidateResults();
        run("svc", "u1", McpToolType.EXECUTE_SQL, SQL_ARGS, counting(calls, select(1)));
        assertEquals(2, calls.get());
    }

    @Test
    @DisplayName("Failed statements and failed batch steps are not cached")
    void failuresNotCached() {
        AtomicInteger calls = new AtomicInteger();
        ToolTestData failed = new SqlExecution("select 1", List.of(StatementResult.selectFailure("boom")), null);
        run("svc", "u1", McpToolType.EXECUTE_SQL, SQL_ARGS, counting(calls, failed));
        run("svc", "u1", McpToolType.EXECUTE_SQL, SQL_ARGS, counting(calls, failed));
        assertEquals(2, calls.get());

        Map<String, Object> batchArgs = Map.of("statements", List.of("select 1", "select x"));
        ToolTestData batch = new BatchExecution(List.of(
            new BatchExecution.StepResult("select 1", true, (SqlExecution) select(1), null),
            new BatchExecution.StepResult("select x", false, null, "bad column")));
        run("svc", "u1", McpToolType.EXECUTE_QUERY_BATCH, batchArgs, counting(calls, batch));
        run("svc", "u1", McpToolType.EXECUTE_QUERY_BATCH, batchArgs, counting(calls, batch));
        assertEquals(4, calls.get());
    }

    @Test
    @DisplayName("Metadata update tools clear the metadata tier")
    void metadataUpdateInvalidatesMetadata() {
        AtomicInteger calls = new AtomicInteger();
        Map<String, Object> args = Map.of("table", "t_mo");
        ToolTestData listing = new TableListData(List.of(), List.of());
        run("svc", "u1", McpToolType.LIST_TABLES, args, counting(calls, listing));
        run("svc", "u1", McpToolType.LIST_TABLES, args, counting(calls, listing));
        assertEquals(1, calls.get());

        run("svc", "u1", McpToolType.UPDATE_TABLE_INFO, args, () -> null);
        run("svc", "u1", McpToolType.LIST_TABLES, args, counting(calls, listing));
        assertEquals(2, calls.get());
    }

    @Test
    @DisplayName("Uncached tool types always execute")
    void uncachedToolType() {
        AtomicInteger calls = new AtomicInteger();
        run("svc", "u1", McpToolType.UPSERT_TERM, Map.of(), counting(calls, null));
        run("svc", "u1", McpToolType.UPSERT_TERM, Map.of(), counting(calls, null));
        assertEquals(2, calls.get());
    }

    @Test
    @DisplayName("Concurrent identical calls share one execution")
    void concurrentCallsShareExecution() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        CountDownLatch release = new CountDownLatch(1);
        ToolTestData data = select(1);
        Supplier<ToolTestData> slow = () -> {
            calls.incrementAndGet();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return data;
        };
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            Future<ToolTestData> first = pool.submit(() -> run("svc", "u1", McpToolType.EXECUTE_SQL, SQL_ARGS, slow));
            while (calls.get() == 0) {
                Thread.onSpinWait();
            }
            List<Future<ToolTestData>> others = List.of(
                pool.submit(() -> run("svc", "u1", McpToolType.EXECUTE_SQL, SQL_ARGS, slow)),
                pool.submit(() -> run("svc", "u1", McpToolType.EXECUTE_SQL, SQL_ARGS, slow)));
            Thread.sleep(100);
            release.countDown();
            assertSame(data, first.get(5, TimeUnit.SECONDS));
            for (Future<ToolTestData> other : others) {
                assertSame(data, other.get(5, TimeUnit.SECONDS));
            }
            assertEquals(1, calls.get());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("An exception is rethrown and not cached")
    void exceptionNotCached() {
        assertThrows(IllegalStateException.class, () -> run("svc", "u1", McpToolType.EXECUTE_SQL, SQL_ARGS,
            () -> { throw new IllegalStateException("db down"); }));
        ToolTestData data = select(1);
        assertSame(data, run("svc", "u1", McpToolType.EXECUTE_SQL, SQL_ARGS, () -> data));
    }

    @Test
    @DisplayName("Historical and today-covering metric results are both cached")
    void metricTiersCached() {
        String todayEnd = LocalDateTime.now().plusDays(1).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        for (String end : List.of("2020-01-01 00:00:00", todayEnd)) {
            AtomicInteger calls = new AtomicInteger();
            Map<String, Object> args = Map.of("metric", "m1", "arguments", Map.of("end_time", end));
            ToolTestData data = new com.dati.mcp.server.pojo.MetricExecution(
                null, Map.of(), List.of(), (SqlExecution) select(1));
            run("svc", "u1", McpToolType.QUERY_METRIC, args, counting(calls, data));
            assertSame(data, run("svc", "u1", McpToolType.QUERY_METRIC, args, counting(calls, data)));
            assertEquals(1, calls.get(), end);
        }
    }

    @Test
    @DisplayName("A hit past 80% of its TTL is served stale and refreshed in the background")
    void staleHitRefreshes() {
        AtomicInteger calls = new AtomicInteger();
        ToolTestData old = select(1);
        ToolTestData fresh = select(2);
        run("svc", "u1", McpToolType.EXECUTE_SQL, SQL_ARGS, counting(calls, old));

        advanceSeconds(60);
        assertSame(old, run("svc", "u1", McpToolType.EXECUTE_SQL, SQL_ARGS, counting(calls, fresh)));
        assertEquals(1, calls.get());

        advanceSeconds(40);
        assertSame(old, run("svc", "u1", McpToolType.EXECUTE_SQL, SQL_ARGS, counting(calls, fresh)));
        assertEquals(2, calls.get());
        assertSame(fresh, run("svc", "u1", McpToolType.EXECUTE_SQL, SQL_ARGS, counting(calls, fresh)));
        assertEquals(2, calls.get());
    }

    @Test
    @DisplayName("A background refresh does not restore an entry cleared by a write")
    void refreshDoesNotResurrectClearedEntry() {
        AtomicInteger calls = new AtomicInteger();
        java.util.List<Runnable> queued = new java.util.ArrayList<>();
        ToolResultCache deferred = new ToolResultCache(now::get, queued::add);
        run(deferred, "svc", "u1", McpToolType.EXECUTE_SQL, SQL_ARGS, () -> select(1));
        advanceSeconds(100);
        run(deferred, "svc", "u1", McpToolType.EXECUTE_SQL, SQL_ARGS, () -> select(9));
        assertEquals(1, queued.size());

        run(deferred, "svc", "u1", McpToolType.EXECUTE_SQL, Map.of("sql", "update t"),
            () -> new SqlExecution("update", List.of(StatementResult.write(1)), null));
        queued.getFirst().run();

        ToolTestData fresh = select(2);
        assertSame(fresh, run(deferred, "svc", "u1", McpToolType.EXECUTE_SQL, SQL_ARGS,
            counting(calls, fresh)));
        assertEquals(1, calls.get());
    }

    @Test
    @DisplayName("A background refresh runs with the caller's request user")
    void refreshCarriesRequestUser() {
        com.dati.auth.authentication.User user = new com.dati.auth.authentication.User();
        user.setId("u1");
        java.util.concurrent.atomic.AtomicReference<String> seen = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.List<Runnable> queued = new java.util.ArrayList<>();
        ToolResultCache deferred = new ToolResultCache(now::get, queued::add);
        Supplier<ToolTestData> loader = () -> {
            seen.set(com.dati.base.RequestContext.currentUserId());
            return select(1);
        };
        com.dati.base.RequestContext.setUser(user);
        try {
            run(deferred, "svc", "u1", McpToolType.EXECUTE_SQL, SQL_ARGS, loader);
            advanceSeconds(100);
            run(deferred, "svc", "u1", McpToolType.EXECUTE_SQL, SQL_ARGS, loader);
        } finally {
            com.dati.base.RequestContext.clear();
        }
        seen.set(null);
        Thread worker = new Thread(queued.getFirst());
        worker.start();
        assertDoesNotThrow(() -> worker.join(5_000));
        assertEquals("u1", seen.get());
    }

    @Test
    @DisplayName("A background refresh of a service-key call runs as a service-key call")
    void refreshCarriesServiceKeyCall() {
        java.util.concurrent.atomic.AtomicReference<Boolean> seen = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.List<Runnable> queued = new java.util.ArrayList<>();
        ToolResultCache deferred = new ToolResultCache(now::get, queued::add);
        Supplier<ToolTestData> loader = () -> {
            seen.set(com.dati.base.RequestContext.isServiceKeyCall());
            return select(1);
        };
        com.dati.base.RequestContext.markServiceKeyCall();
        try {
            run(deferred, "svc", null, McpToolType.EXECUTE_SQL, SQL_ARGS, loader);
            advanceSeconds(100);
            run(deferred, "svc", null, McpToolType.EXECUTE_SQL, SQL_ARGS, loader);
        } finally {
            com.dati.base.RequestContext.clear();
        }
        seen.set(null);
        Thread worker = new Thread(queued.getFirst());
        worker.start();
        assertDoesNotThrow(() -> worker.join(5_000));
        assertEquals(Boolean.TRUE, seen.get());
    }

    private void advanceSeconds(long seconds) {
        now.addAndGet(TimeUnit.SECONDS.toNanos(seconds));
    }

    private ToolTestData run(String serviceId, String userId, McpToolType type,
                             Map<String, Object> args, Supplier<ToolTestData> loader) {
        return run(cache, serviceId, userId, type, args, loader);
    }

    private ToolTestData run(ToolResultCache target, String serviceId, String userId, McpToolType type,
                             Map<String, Object> args, Supplier<ToolTestData> loader) {
        return target.getOrExecute(scope(serviceId, 1, userId), type, type.name().toLowerCase(), args,
            java.time.ZoneOffset.UTC, loader);
    }

    private ToolResultCache.Scope scope(String serviceId, int version, String userId) {
        return new ToolResultCache.Scope(serviceId, version, userId, "scope", Set.of(), Set.of("ds1"));
    }

    private Supplier<ToolTestData> counting(AtomicInteger calls, ToolTestData data) {
        return () -> {
            calls.incrementAndGet();
            return data;
        };
    }

    private ToolTestData select(int value) {
        return new SqlExecution("select 1", List.of(StatementResult.select(
            List.of("c"), List.of(List.<Object>of(value)), false)), null);
    }

    private Map<String, Object> orderedMap() {
        return Map.of("a", "1", "b", "2");
    }

    private Map<String, Object> reversedMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("b", "2");
        map.put("a", "1");
        return map;
    }
}
