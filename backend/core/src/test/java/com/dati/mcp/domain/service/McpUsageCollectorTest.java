package com.dati.mcp.domain.service;

import com.dati.mcp.audit.LogSpool;
import com.dati.mcp.repository.dao.McpInvocationLogDAO;
import com.dati.mcp.repository.dao.McpUsageDailyStatDAO;
import com.dati.mcp.repository.po.McpInvocationLogPO;
import com.dati.mcp.repository.po.McpUsageDailyStatPO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.CannotCreateTransactionException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("McpUsageCollector tests")
class McpUsageCollectorTest {

    @Mock
    private McpInvocationLogDAO logDAO;

    @Mock
    private McpUsageDailyStatDAO dailyStatDAO;

    @Captor
    ArgumentCaptor<List<McpInvocationLogPO>> logsCaptor;

    @TempDir
    Path spoolDir;

    private LogSpool spool;
    private McpUsageCollector collector;

    @BeforeEach
    void setUp() {
        spool = new LogSpool(spoolDir.toString());
        // enabled = true, batchSize = 100
        collector = new McpUsageCollector(logDAO, dailyStatDAO, spool, true, 100);
    }

    @Test
    @DisplayName("Should buffer record in memory and update counters")
    void shouldBufferRecordInMemory() {
        collector.record("svc-1", "tools/call", "execute_sql", "user-1", "Admin", "127.0.0.1", "127.0.0.1", true, 45L, null);

        assertThat(collector.getBufferedLogCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("Should do nothing when collector is disabled")
    void shouldDoNothingWhenDisabled() {
        McpUsageCollector disabledCollector = new McpUsageCollector(logDAO, dailyStatDAO, spool, false, 100);
        disabledCollector.record("svc-1", "tools/call", "execute_sql", "user-1", "Admin", "127.0.0.1", "127.0.0.1", true, 45L, null);

        assertThat(disabledCollector.getBufferedLogCount()).isEqualTo(0);
        disabledCollector.flush();

        verify(logDAO, never()).saveAll(any());
        verify(dailyStatDAO, never()).incrementStat(anyString(), anyString(), anyString(), anyLong(), anyLong(), anyLong(), anyLong(), anyLong());
    }

    @Test
    @DisplayName("Should record the caller address and the calling application together")
    void shouldRecordClientIpAndClientApp() {
        collector.record("svc-1", "tools/call", "execute_sql", null, null, "10.1.2.3", "10.0.0.5", "Claude Code", "2.1.7",
            true, 45L, null, null, null, null, null);

        collector.flush();

        verify(logDAO).saveAll(logsCaptor.capture());
        assertThat(logsCaptor.getValue()).singleElement().satisfies(log -> {
            assertThat(log.getId()).isNotBlank();
            assertThat(log.getClientIp()).isEqualTo("10.1.2.3");
            assertThat(log.getPeerIp()).isEqualTo("10.0.0.5");
            assertThat(log.getClientApp()).isEqualTo("Claude Code");
            assertThat(log.getClientVersion()).isEqualTo("2.1.7");
        });
    }

    @Test
    @DisplayName("Should record no calling application when the shorter overload is used")
    void shouldRecordNoClientAppWithoutOne() {
        collector.record("svc-1", "tools/call", "execute_sql", "user-1", "Admin", "127.0.0.1", "127.0.0.1", true, 45L, null);

        collector.flush();

        verify(logDAO).saveAll(logsCaptor.capture());
        assertThat(logsCaptor.getValue()).singleElement().satisfies(log -> {
            assertThat(log.getClientIp()).isEqualTo("127.0.0.1");
            assertThat(log.getPeerIp()).isEqualTo("127.0.0.1");
            assertThat(log.getClientApp()).isNull();
            assertThat(log.getClientVersion()).isNull();
        });
    }

    @Test
    @DisplayName("Should fit long evidence fields to their column widths and remove NUL characters")
    void shouldFitLongFieldsToColumns() {
        collector.record("svc-1", "tools/call", "t".repeat(140) + "\0", "u".repeat(70), "n".repeat(70),
            "1".repeat(50), "2".repeat(50), "a".repeat(140), "v".repeat(70),
            false, 10L, "e".repeat(100) + "\0" + "e".repeat(600),
            "p".repeat(100) + "\0" + "p".repeat(60000), "s".repeat(60001), "m".repeat(140), 3);

        collector.flush();

        verify(logDAO).saveAll(logsCaptor.capture());
        McpInvocationLogPO row = logsCaptor.getValue().getFirst();
        assertThat(row.getId()).hasSize(36);
        assertThat(row.getToolName()).isEqualTo("t".repeat(128));
        assertThat(row.getCallerId()).hasSize(64);
        assertThat(row.getCallerName()).hasSize(64);
        assertThat(row.getClientIp()).hasSize(45);
        assertThat(row.getPeerIp()).hasSize(45);
        assertThat(row.getClientApp()).hasSize(128);
        assertThat(row.getClientVersion()).hasSize(64);
        assertThat(row.getErrorMessage()).hasSize(500).doesNotContain("\0");
        assertThat(row.getRequestParams()).hasSize(60000).doesNotContain("\0");
        assertThat(row.getExecutedSql()).hasSize(60000);
        assertThat(row.getMetricCode()).hasSize(128);
        verify(dailyStatDAO).incrementStat("svc-1", "t".repeat(128), LocalDate.now().toString(),
            1L, 0L, 1L, 10L, 10L);
    }

    @Test
    @DisplayName("Should spool the batch when the database is unavailable and replay it after recovery")
    void shouldSpoolAndReplayAfterDatabaseRecovery() throws Exception {
        var available = new java.util.concurrent.atomic.AtomicBoolean(false);
        when(logDAO.saveAll(anyList())).thenAnswer(invocation -> {
            if (!available.get()) {
                throw new CannotCreateTransactionException("database unavailable");
            }
            return List.of();
        });
        when(dailyStatDAO.incrementStat(anyString(), anyString(), anyString(), anyLong(), anyLong(), anyLong(), anyLong(), anyLong()))
            .thenAnswer(invocation -> {
                if (!available.get()) {
                    throw new CannotCreateTransactionException("database unavailable");
                }
                return 1;
            });

        collector.record("svc-1", "tools/call", "tool_a", null, null, "10.0.0.1", "10.0.0.1", "Claude Code", "2.1.7", true, 10L, null, null, null, null, null);
        collector.record("svc-1", "tools/call", "tool_b", null, null, "10.0.0.1", "10.0.0.1", "Claude Code", "2.1.7", true, 10L, null, null, null, null, null);
        collector.record("svc-1", "tools/call", "tool_c", null, null, "10.0.0.1", "10.0.0.1", "Claude Code", "2.1.7", true, 10L, null, null, null, null, null);

        collector.flush();

        assertThat(collector.getBufferedLogCount()).isZero();
        List<String> spooled = Files.readAllLines(spoolDir.resolve("invocation.jsonl"));
        assertThat(spooled).hasSize(3);
        verify(logDAO, times(1)).saveAll(anyList());
        verify(dailyStatDAO, never()).save(any(McpUsageDailyStatPO.class));

        available.set(true);
        collector.flush();

        assertThat(spoolDir.resolve("invocation.jsonl")).doesNotExist();
        assertThat(spoolDir.resolve("invocation.replaying")).doesNotExist();
        verify(logDAO, times(2)).saveAll(logsCaptor.capture());
        List<McpInvocationLogPO> failed = logsCaptor.getAllValues().get(0);
        List<McpInvocationLogPO> replayed = logsCaptor.getAllValues().get(1);
        assertThat(replayed).extracting(McpInvocationLogPO::getId)
            .containsExactlyElementsOf(failed.stream().map(McpInvocationLogPO::getId).toList());
        assertThat(replayed).extracting(McpInvocationLogPO::getToolName)
            .containsExactly("tool_a", "tool_b", "tool_c");
        ArgumentCaptor<Long> totalCaptor = ArgumentCaptor.forClass(Long.class);
        verify(dailyStatDAO, times(6)).incrementStat(anyString(), anyString(), anyString(), totalCaptor.capture(),
            anyLong(), anyLong(), anyLong(), anyLong());
        assertThat(totalCaptor.getAllValues()).containsOnly(1L);

        spool.append(LogSpool.INVOCATION, replayed);
        collector.flush();

        assertThat(spoolDir.resolve("invocation.jsonl")).doesNotExist();
        verify(logDAO, times(3)).saveAll(anyList());
    }

    @Test
    @DisplayName("Should retry each row and write a refused row to the rejected file")
    void shouldRetryEachRowAndRejectBadRows() throws Exception {
        when(logDAO.saveAll(anyList())).thenAnswer(invocation -> {
            List<McpInvocationLogPO> rows = invocation.getArgument(0);
            if (rows.size() > 1) {
                throw new DataIntegrityViolationException("batch rejected");
            }
            if ("bad_tool".equals(rows.getFirst().getToolName())) {
                throw new DataIntegrityViolationException("bad row");
            }
            return rows;
        });
        collector.record("svc-1", "tools/call", "good_a", null, null, null, null, true, 10L, null);
        collector.record("svc-1", "tools/call", "bad_tool", null, null, null, null, false, 10L, "bad");
        collector.record("svc-1", "tools/call", "good_b", null, null, null, null, true, 10L, null);

        collector.flush();

        assertThat(collector.getBufferedLogCount()).isZero();
        verify(logDAO, times(4)).saveAll(anyList());
        List<String> rejected = Files.readAllLines(spoolDir.resolve("invocation.rejected.jsonl"));
        assertThat(rejected).hasSize(1);
        assertThat(rejected.getFirst()).contains("bad_tool");
    }

    @Test
    @DisplayName("Should write rejected rows to the rejected file before returning rows left by a connection failure")
    void shouldWriteRejectedRowsBeforeReturningRowsWhenConnectionDrops() throws Exception {
        when(logDAO.saveAll(anyList())).thenAnswer(invocation -> {
            List<McpInvocationLogPO> rows = invocation.getArgument(0);
            if (rows.size() > 1) {
                throw new DataIntegrityViolationException("batch rejected");
            }
            if ("bad_row".equals(rows.getFirst().getToolName())) {
                throw new DataIntegrityViolationException("bad row");
            }
            throw new CannotCreateTransactionException("database unavailable");
        });
        collector.record("svc-1", "tools/call", "bad_row", null, null, null, null, true, 10L, null);
        collector.record("svc-1", "tools/call", "down_row", null, null, null, null, true, 10L, null);

        collector.flush();

        List<String> rejected = Files.readAllLines(spoolDir.resolve("invocation.rejected.jsonl"));
        assertThat(rejected).hasSize(1);
        assertThat(rejected.getFirst()).contains("bad_row");
        List<String> pending = Files.readAllLines(spoolDir.resolve("invocation.jsonl"));
        assertThat(pending).hasSize(1);
        assertThat(pending.getFirst()).contains("down_row");
    }

    @Test
    @DisplayName("Should treat a duplicate key wrapped in a data integrity error as already written")
    void shouldTreatWrappedDuplicateKeyAsAlreadyWritten() {
        when(logDAO.saveAll(anyList())).thenThrow(new DataIntegrityViolationException("could not execute statement",
            new java.sql.SQLException("Duplicate entry 'id' for key 'PRIMARY'", "23000", 1062)));
        collector.record("svc-1", "tools/call", "repeat", null, null, null, null, true, 10L, null);

        collector.flush();

        assertThat(spoolDir.resolve("invocation.rejected.jsonl")).doesNotExist();
        assertThat(spoolDir.resolve("invocation.jsonl")).doesNotExist();
        assertThat(spoolDir.resolve("invocation.replaying")).doesNotExist();
    }

    @Test
    @DisplayName("Should spool the whole batch when every row fails retry with an unrecognised error and replay it later")
    void shouldSpoolWholeBatchWhenEveryRowFailsRetry() throws Exception {
        var failing = new java.util.concurrent.atomic.AtomicBoolean(true);
        when(logDAO.saveAll(anyList())).thenAnswer(invocation -> {
            List<McpInvocationLogPO> rows = invocation.getArgument(0);
            if (failing.get() && rows.size() > 1) {
                throw new DataIntegrityViolationException("batch rejected");
            }
            if (failing.get()) {
                throw new IllegalStateException("unrecognised write failure");
            }
            return rows;
        });
        collector.record("svc-1", "tools/call", "first", null, null, null, null, true, 10L, null);
        collector.record("svc-1", "tools/call", "second", null, null, null, null, true, 10L, null);

        collector.flush();

        assertThat(spoolDir.resolve("invocation.rejected.jsonl")).doesNotExist();
        List<String> pending = Files.readAllLines(spoolDir.resolve("invocation.jsonl"));
        assertThat(pending).hasSize(2);
        assertThat(pending.get(0)).contains("first");
        assertThat(pending.get(1)).contains("second");

        failing.set(false);
        collector.flush();

        assertThat(spoolDir.resolve("invocation.jsonl")).doesNotExist();
        assertThat(spoolDir.resolve("invocation.replaying")).doesNotExist();
        assertThat(spoolDir.resolve("invocation.rejected.jsonl")).doesNotExist();
    }

    @Test
    @DisplayName("Should spool a record when the in-memory queue is full instead of dropping it")
    void shouldSpoolWhenQueueIsFull() throws Exception {
        var largeBatchCollector = new McpUsageCollector(logDAO, dailyStatDAO, spool, true, 20000);
        for (int i = 0; i < 10000; i++) {
            largeBatchCollector.record("svc-1", "tools/call", "execute_sql", "user-1", "Admin", "127.0.0.1", "127.0.0.1", true, 5L, null);
        }
        largeBatchCollector.record("svc-1", "tools/call", "overflow_tool", "user-1", "Admin", "127.0.0.1", "127.0.0.1", true, 5L, null);

        assertThat(largeBatchCollector.getBufferedLogCount()).isEqualTo(10000);
        List<String> spooled = Files.readAllLines(spoolDir.resolve("invocation.jsonl"));
        assertThat(spooled).hasSize(1);
        assertThat(spooled.getFirst()).contains("overflow_tool");

        when(dailyStatDAO.incrementStat(anyString(), anyString(), anyString(), anyLong(), anyLong(), anyLong(), anyLong(), anyLong()))
            .thenReturn(1);
        largeBatchCollector.flush();

        assertThat(largeBatchCollector.getBufferedLogCount()).isZero();
        assertThat(spoolDir.resolve("invocation.jsonl")).doesNotExist();
        verify(logDAO, times(2)).saveAll(logsCaptor.capture());
        assertThat(logsCaptor.getAllValues().get(0)).hasSize(10000);
        assertThat(logsCaptor.getAllValues().get(1)).singleElement()
            .extracting(McpInvocationLogPO::getToolName).isEqualTo("overflow_tool");
    }

    @Test
    @DisplayName("Should flush buffered logs and increment daily stat when row exists")
    void shouldFlushAndIncrementDailyStatWhenRowExists() {
        Instant before = Instant.now();
        collector.record("svc-1", "tools/call", "execute_sql", "user-1", "Admin", "127.0.0.1", "127.0.0.1", true, 45L, null);
        collector.record("svc-1", "tools/call", "execute_sql", "user-1", "Admin", "127.0.0.1", "127.0.0.1", false, 120L, "SQL error");
        Instant recorded = Instant.now();

        when(dailyStatDAO.incrementStat(eq("svc-1"), eq("execute_sql"), eq(LocalDate.now().toString()), eq(2L), eq(1L), eq(1L), eq(165L), eq(120L)))
            .thenReturn(1);

        collector.flush();

        verify(logDAO).saveAll(logsCaptor.capture());
        assertThat(logsCaptor.getValue()).hasSize(2)
            .allSatisfy(log -> assertThat(log.getCreatedAt()).isBetween(before, recorded));
        assertThat(collector.getBufferedLogCount()).isEqualTo(0);
    }

    @Test
    @DisplayName("Should retry an unpersisted daily total without duplicating the invocation log")
    void shouldRetryUnwrittenDailyTotal() {
        collector.record("svc-1", "tools/call", "execute_sql", null, null, null, null, false, 50L, "Failed");
        when(dailyStatDAO.save(any(McpUsageDailyStatPO.class)))
            .thenThrow(new DataIntegrityViolationException("Insert rejected"))
            .thenAnswer(invocation -> invocation.getArgument(0));

        collector.flush();
        collector.flush();
        collector.flush();

        ArgumentCaptor<McpUsageDailyStatPO> stats = ArgumentCaptor.forClass(McpUsageDailyStatPO.class);
        verify(dailyStatDAO, times(2)).save(stats.capture());
        assertThat(stats.getAllValues()).allSatisfy(row -> {
            assertThat(row.getTotalCalls()).isOne();
            assertThat(row.getFailedCalls()).isOne();
            assertThat(row.getTotalDurationMs()).isEqualTo(50L);
        });
        verify(logDAO).saveAll(any());
    }

    @Test
    @DisplayName("Should apply a retained delta to the row inserted by another collector")
    void shouldUpdateCompetingInsertOnRetry() {
        collector.record("svc-1", "tools/call", "execute_sql", null, null, null, null, true, 45L, null);
        when(dailyStatDAO.incrementStat(eq("svc-1"), eq("execute_sql"), anyString(),
            eq(1L), eq(1L), eq(0L), eq(45L), eq(45L))).thenReturn(0, 1);
        when(dailyStatDAO.save(any(McpUsageDailyStatPO.class)))
            .thenThrow(new DataIntegrityViolationException("Duplicate daily stat"));

        collector.flush();
        collector.flush();
        collector.flush();

        verify(dailyStatDAO, times(2)).incrementStat(eq("svc-1"), eq("execute_sql"), anyString(),
            eq(1L), eq(1L), eq(0L), eq(45L), eq(45L));
        verify(dailyStatDAO).save(any(McpUsageDailyStatPO.class));
        verify(logDAO).saveAll(any());
    }

    @Test
    @DisplayName("Should insert new daily stat row when increment returns 0 rows updated")
    void shouldInsertDailyStatWhenRowDoesNotExist() {
        collector.record("svc-1", "tools/call", "execute_sql", "user-1", "Admin", "127.0.0.1", "127.0.0.1", true, 50L, null);

        when(dailyStatDAO.incrementStat(anyString(), anyString(), anyString(), anyLong(), anyLong(), anyLong(), anyLong(), anyLong()))
            .thenReturn(0);

        collector.flush();

        ArgumentCaptor<McpUsageDailyStatPO> statCaptor = ArgumentCaptor.forClass(McpUsageDailyStatPO.class);
        verify(dailyStatDAO).save(statCaptor.capture());
        McpUsageDailyStatPO savedStat = statCaptor.getValue();
        assertThat(savedStat.getServiceId()).isEqualTo("svc-1");
        assertThat(savedStat.getToolName()).isEqualTo("execute_sql");
        assertThat(savedStat.getTotalCalls()).isEqualTo(1L);
        assertThat(savedStat.getSuccessCalls()).isEqualTo(1L);
        assertThat(savedStat.getFailedCalls()).isEqualTo(0L);
        assertThat(savedStat.getTotalDurationMs()).isEqualTo(50L);
        assertThat(savedStat.getMaxDurationMs()).isEqualTo(50L);
    }

    @Test
    @DisplayName("Should keep today's accumulator after flush and remove it once stale")
    void shouldRemoveStaleAccumulatorAfterDayRollover() {
        collector.record("svc-1", "tools/call", "execute_sql", "user-1", "Admin", "127.0.0.1", "127.0.0.1", true, 45L, null);

        when(dailyStatDAO.incrementStat(anyString(), anyString(), anyString(), anyLong(), anyLong(), anyLong(), anyLong(), anyLong()))
            .thenReturn(1);

        // Normal flush drains counters but keeps the entry: same-day calls keep accumulating into it
        collector.flushDailyStats(LocalDate.now().toString());
        assertThat(collector.accumulatorEntryCount()).isEqualTo(1);
        verify(dailyStatDAO, times(1)).incrementStat(anyString(), anyString(), anyString(), anyLong(), anyLong(), anyLong(), anyLong(), anyLong());

        // After midnight the entry becomes stale (new records only target today's key): no residual
        // counters are drained, the entry is dropped, and no second DB update happens
        collector.flushDailyStats(LocalDate.now().plusDays(1).toString());
        assertThat(collector.accumulatorEntryCount()).isZero();
        verify(dailyStatDAO, times(1)).incrementStat(anyString(), anyString(), anyString(), anyLong(), anyLong(), anyLong(), anyLong(), anyLong());
    }
}
