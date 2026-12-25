package com.dati.mcp.domain.service;

import com.dati.common.ColumnText;
import com.dati.mcp.audit.LogSpool;
import com.dati.mcp.repository.dao.McpInvocationLogDAO;
import com.dati.mcp.repository.dao.McpUsageDailyStatDAO;
import com.dati.mcp.repository.po.McpInvocationLogPO;
import com.dati.mcp.repository.po.McpUsageDailyStatPO;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/**
 * In-memory micro-batch collector for MCP usage statistics.
 * Request path aggregates counters and queues log records in memory; when the in-memory queue is full, the
 * request thread appends the record to the on-disk spool itself.
 * Background scheduled task periodically flushes buffered logs and increments daily statistics in batches.
 * Records that cannot reach the database, including those queued while the in-memory queue is full, go to
 * the on-disk spool and are replayed once a later write succeeds.
 */
@Slf4j
@Component
public class McpUsageCollector {

    private static final int MAX_QUEUE_CAPACITY = 10000;
    private static final int MAX_ERROR_LENGTH = 500;
    private static final int MAX_EVIDENCE_LENGTH = 60000;
    private static final int MAX_SERVICE_ID_LENGTH = 64;
    private static final int MAX_METHOD_LENGTH = 32;
    private static final int MAX_TOOL_NAME_LENGTH = 128;
    private static final int MAX_CALLER_ID_LENGTH = 64;
    private static final int MAX_CALLER_NAME_LENGTH = 64;
    private static final int MAX_ADDRESS_LENGTH = 45;
    private static final int MAX_CLIENT_APP_LENGTH = 128;
    private static final int MAX_CLIENT_VERSION_LENGTH = 64;
    private static final int MAX_METRIC_CODE_LENGTH = 128;

    private final McpInvocationLogDAO logDAO;
    private final McpUsageDailyStatDAO dailyStatDAO;
    private final LogSpool spool;
    private final boolean enabled;
    private final int batchSize;

    private final ConcurrentLinkedQueue<McpInvocationLogPO> logQueue = new ConcurrentLinkedQueue<>();
    private final Semaphore queueCapacity = new Semaphore(MAX_QUEUE_CAPACITY);
    private final ConcurrentHashMap<StatKey, StatAccumulator> accumulators = new ConcurrentHashMap<>();
    private final AtomicBoolean flushing = new AtomicBoolean(false);

    public record StatKey(String serviceId, String toolName, String statDate) {
    }

    public static class StatAccumulator {
        private final LongAdder total = new LongAdder();
        private final LongAdder success = new LongAdder();
        private final LongAdder failed = new LongAdder();
        private final LongAdder duration = new LongAdder();
        private final AtomicLong maxDuration = new AtomicLong(0);

        public void record(boolean isSuccess, long durationMs) {
            total.increment();
            if (isSuccess) {
                success.increment();
            } else {
                failed.increment();
            }
            duration.add(durationMs);
            maxDuration.accumulateAndGet(durationMs, Math::max);
        }

        public DeltaSnapshot drain() {
            long deltaTotal = total.sumThenReset();
            if (deltaTotal == 0) {
                return null;
            }
            long deltaSuccess = success.sumThenReset();
            long deltaFailed = failed.sumThenReset();
            long deltaDuration = duration.sumThenReset();
            long max = maxDuration.getAndSet(0);
            return new DeltaSnapshot(deltaTotal, deltaSuccess, deltaFailed, deltaDuration, max);
        }

        /** Re-accumulate a drained snapshot (used to retry after a failed DB flush). */
        public void mergeBack(DeltaSnapshot delta) {
            total.add(delta.total());
            success.add(delta.success());
            failed.add(delta.failed());
            duration.add(delta.duration());
            maxDuration.accumulateAndGet(delta.maxDuration(), Math::max);
        }
    }

    public record DeltaSnapshot(long total, long success, long failed, long duration, long maxDuration) {
    }

    public McpUsageCollector(McpInvocationLogDAO logDAO,
                             McpUsageDailyStatDAO dailyStatDAO,
                             LogSpool spool,
                             @Value("${dati.mcp.stats.enabled:true}") boolean enabled,
                             @Value("${dati.mcp.stats.batch-size:100}") int batchSize) {
        this.logDAO = logDAO;
        this.dailyStatDAO = dailyStatDAO;
        this.spool = spool;
        this.enabled = enabled;
        this.batchSize = batchSize;
    }

    public void record(String serviceId, String method, String toolName,
                       String callerId, String callerName, String clientIp, String peerIp,
                       boolean success, long durationMs, String errorMessage) {
        record(serviceId, method, toolName, callerId, callerName, clientIp, peerIp, null, null,
            success, durationMs, errorMessage, null, null, null, null);
    }

    /**
     * Buffers one invocation and adds it to the day's counters.
     *
     * @param clientIp      the caller's address, checked against the allowlist and shown as the service's last caller
     * @param peerIp        the connection peer address; differs from clientIp when a registered proxy forwarded the call
     * @param clientApp     the calling application's name, resolved from the endpoint handshake or its user agent
     * @param clientVersion the calling application's version reported during the initialize handshake
     */
    public void record(String serviceId, String method, String toolName,
                       String callerId, String callerName, String clientIp, String peerIp, String clientApp,
                       String clientVersion, boolean success, long durationMs, String errorMessage,
                       String requestParams, String executedSql, String metricCode, Integer rowCount) {
        if (!enabled || serviceId == null) {
            return;
        }

        try {
            String fittedServiceId = ColumnText.fit(serviceId, MAX_SERVICE_ID_LENGTH);
            String safeToolName = ColumnText.fit(toolName == null ? "" : toolName, MAX_TOOL_NAME_LENGTH);
            String statDate = LocalDate.now().toString();

            // 1. Accumulate in-memory counters (nanosecond-level lock-free CAS)
            StatKey key = new StatKey(fittedServiceId, safeToolName, statDate);
            accumulators.computeIfAbsent(key, k -> new StatAccumulator()).record(success, durationMs);

            // 2. Buffer raw invocation log
            McpInvocationLogPO po = new McpInvocationLogPO();
            po.setId(UUID.randomUUID().toString());
            po.setCreatedAt(Instant.now());
            po.setServiceId(fittedServiceId);
            po.setMethod(ColumnText.fit(method != null ? method : "", MAX_METHOD_LENGTH));
            po.setToolName(safeToolName);
            po.setCallerId(ColumnText.fit(callerId, MAX_CALLER_ID_LENGTH));
            po.setCallerName(ColumnText.fit(callerName, MAX_CALLER_NAME_LENGTH));
            po.setClientIp(ColumnText.fit(clientIp, MAX_ADDRESS_LENGTH));
            po.setPeerIp(ColumnText.fit(peerIp, MAX_ADDRESS_LENGTH));
            po.setClientApp(ColumnText.fit(clientApp, MAX_CLIENT_APP_LENGTH));
            po.setClientVersion(ColumnText.fit(clientVersion, MAX_CLIENT_VERSION_LENGTH));
            po.setSuccess(success);
            po.setDurationMs(durationMs);
            po.setStatDate(statDate);
            if (errorMessage != null && !errorMessage.isBlank()) {
                po.setErrorMessage(ColumnText.fit(errorMessage, MAX_ERROR_LENGTH));
            }
            po.setRequestParams(ColumnText.fit(requestParams, MAX_EVIDENCE_LENGTH));
            po.setExecutedSql(ColumnText.fit(executedSql, MAX_EVIDENCE_LENGTH));
            po.setMetricCode(ColumnText.fit(metricCode, MAX_METRIC_CODE_LENGTH));
            po.setRowCount(rowCount);

            if (queueCapacity.tryAcquire()) {
                logQueue.offer(po);
            } else {
                spool.append(LogSpool.INVOCATION, List.of(po));
                log.warn("MCP usage log queue is full; spooled the log of service {}", fittedServiceId);
            }

            // 3. Eager flush if batch size threshold is reached
            if (logQueue.size() >= batchSize) {
                Thread.startVirtualThread(this::flush);
            }
        } catch (Exception e) {
            log.warn("Failed to record MCP usage for service {}: {}", serviceId, e.getMessage());
        }
    }

    @Scheduled(fixedDelayString = "${dati.mcp.stats.flush-interval-seconds:10}", timeUnit = TimeUnit.SECONDS)
    public void flush() {
        if (!flushing.compareAndSet(false, true)) {
            return;
        }
        try {
            flushLogs();
            flushDailyStats();
        } catch (Exception e) {
            log.warn("Failed to flush MCP usage buffer: {}", e.getMessage(), e);
        } finally {
            flushing.set(false);
        }
    }

    private void flushLogs() {
        boolean databaseDown = false;
        try {
            List<McpInvocationLogPO> batch = new ArrayList<>(batchSize);
            McpInvocationLogPO item;
            while ((item = logQueue.poll()) != null) {
                queueCapacity.release();
                batch.add(item);
                if (batch.size() >= batchSize) {
                    databaseDown = writeLive(batch, databaseDown);
                    batch.clear();
                }
            }
            if (!batch.isEmpty()) {
                databaseDown = writeLive(batch, databaseDown);
            }
        } catch (RuntimeException e) {
            log.error("Failed to flush MCP usage logs: {}", e.getMessage(), e);
            return;
        }
        if (!databaseDown) {
            replaySpool();
        }
    }

    /** Writes one drained batch, or spools it when the database was already unavailable in this flush. */
    private boolean writeLive(List<McpInvocationLogPO> batch, boolean databaseDown) {
        if (databaseDown) {
            spool.append(LogSpool.INVOCATION, batch);
            return true;
        }
        List<McpInvocationLogPO> unwritten = write(batch);
        if (!unwritten.isEmpty()) {
            spool.append(LogSpool.INVOCATION, unwritten);
            log.warn("Spooled {} MCP invocation logs because the database is unavailable", unwritten.size());
            return true;
        }
        spool.clearReplayWait(LogSpool.INVOCATION);
        return false;
    }

    private void replaySpool() {
        try {
            spool.replay(LogSpool.INVOCATION, McpInvocationLogPO.class, batchSize, this::write);
        } catch (RuntimeException e) {
            log.warn("Could not replay spooled MCP invocation logs: {}", e.getMessage());
        }
    }

    /**
     * Writes one batch, falling back to single-row writes when the batch was refused. Rows the database
     * refuses on their own go to the rejected file. When every row fails with an error that is neither a
     * row refusal nor a known database failure, the whole batch is returned as unwritten so it is spooled
     * instead of rejected. Returns rows left unwritten because the database was unreachable.
     */
    private List<McpInvocationLogPO> write(List<McpInvocationLogPO> rows) {
        try {
            logDAO.saveAll(rows);
            return List.of();
        } catch (RuntimeException e) {
            if (LogSpool.databaseUnavailable(e)) {
                return rows;
            }
            return retryRows(rows);
        }
    }

    private List<McpInvocationLogPO> retryRows(List<McpInvocationLogPO> rows) {
        List<McpInvocationLogPO> rejected = new ArrayList<>();
        boolean allRowRefusals = true;
        for (int i = 0; i < rows.size(); i++) {
            McpInvocationLogPO row = rows.get(i);
            try {
                logDAO.saveAll(List.of(row));
            } catch (RuntimeException e) {
                if (LogSpool.duplicateKey(e)) {
                    continue;
                }
                if (LogSpool.databaseUnavailable(e)) {
                    writeRejected(rows, rejected);
                    return rows.subList(i, rows.size());
                }
                if (!(e instanceof DataIntegrityViolationException)) {
                    allRowRefusals = false;
                }
                rejected.add(row);
            }
        }
        if (!rejected.isEmpty() && rejected.size() == rows.size() && !allRowRefusals) {
            return rows;
        }
        writeRejected(rows, rejected);
        return List.of();
    }

    private void writeRejected(List<McpInvocationLogPO> rows, List<McpInvocationLogPO> rejected) {
        if (rejected.isEmpty()) {
            return;
        }
        spool.reject(LogSpool.INVOCATION, rejected);
        log.error("Rejected {} of {} MCP invocation log rows after retrying each row", rejected.size(), rows.size());
    }

    private void flushDailyStats() {
        flushDailyStats(LocalDate.now().toString());
    }

    /**
     * Drain in-memory counters into the daily stat table.
     *
     * <p>Records are always stamped with the current date, so an entry whose {@code statDate}
     * differs from {@code today} can never receive new records again. Once its residual counters
     * are flushed (or proven empty) it is removed from the map, keeping the accumulator map
     * bounded to the currently active day instead of growing forever.
     * The {@code today} parameter is package-private so tests can simulate day rollover;
     * production always passes {@link LocalDate#now()}.
     */
    void flushDailyStats(String today) {
        if (accumulators.isEmpty()) {
            return;
        }
        for (var entry : accumulators.entrySet()) {
            StatKey key = entry.getKey();
            StatAccumulator accumulator = entry.getValue();
            DeltaSnapshot delta = accumulator.drain();
            boolean stale = !today.equals(key.statDate());
            if (delta == null || delta.total() == 0) {
                if (stale) {
                    accumulators.remove(key, accumulator);
                }
                continue;
            }
            try {
                int updated = dailyStatDAO.incrementStat(
                    key.serviceId(), key.toolName(), key.statDate(),
                    delta.total(), delta.success(), delta.failed(), delta.duration(), delta.maxDuration()
                );
                if (updated == 0) {
                    McpUsageDailyStatPO newRow = new McpUsageDailyStatPO();
                    newRow.setServiceId(key.serviceId());
                    newRow.setToolName(key.toolName());
                    newRow.setStatDate(key.statDate());
                    newRow.setTotalCalls(delta.total());
                    newRow.setSuccessCalls(delta.success());
                    newRow.setFailedCalls(delta.failed());
                    newRow.setTotalDurationMs(delta.duration());
                    newRow.setMaxDurationMs(delta.maxDuration());
                    dailyStatDAO.save(newRow);
                }
                if (stale) {
                    accumulators.remove(key, accumulator);
                }
            } catch (Exception e) {
                // Re-accumulate the drained delta so the next flush retries it
                accumulator.mergeBack(delta);
                log.warn("Failed to increment daily stat for service {} tool {}: {}", key.serviceId(), key.toolName(), e.getMessage());
            }
        }
    }

    @PreDestroy
    public void onShutdown() {
        log.info("Flushing MCP usage stats on shutdown...");
        flush();
    }

    public int getBufferedLogCount() {
        return logQueue.size();
    }

    /** Number of currently tracked per-day accumulators (package-private test hook). */
    int accumulatorEntryCount() {
        return accumulators.size();
    }
}
