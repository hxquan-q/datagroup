package com.dati.mcp.audit;

import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.common.JsonUtils;
import com.dati.mcp.domain.service.ToolExecuteException;
import com.dati.mcp.server.pojo.BatchExecution;
import com.dati.mcp.server.pojo.MetadataUpdateData;
import com.dati.mcp.server.pojo.MetricExecution;
import com.dati.mcp.server.pojo.SampleData;
import com.dati.mcp.server.pojo.SqlExecution;
import com.dati.mcp.server.pojo.StatementResult;
import com.dati.mcp.server.pojo.ToolTestData;
import lombok.extern.slf4j.Slf4j;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Supplier;

@Slf4j
@Component
public class McpAuditTrail {
    private static final int SQL_LIMIT = 8192;
    private static final int ARGUMENTS_LIMIT = 8192;
    private static final int MESSAGE_LIMIT = 1024;
    private static final ThreadLocal<Call> CURRENT = new ThreadLocal<>();
    private static final int CAPACITY = 4096;
    private static final int BATCH_SIZE = 256;

    private final McpAuditStore store;
    private final LogSpool spool;
    private final int retentionDays;
    private final ConcurrentLinkedQueue<McpAuditEvent> queue = new ConcurrentLinkedQueue<>();
    private final Semaphore capacity = new Semaphore(CAPACITY);
    private final LongAdder overflowed = new LongAdder();

    public McpAuditTrail(McpAuditStore store, LogSpool spool,
                         @Value("${dati.mcp.audit.retention-days:30}") int retentionDays) {
        if (retentionDays < 1) {
            throw new IllegalArgumentException("MCP audit retention must be positive");
        }
        this.store = store;
        this.spool = spool;
        this.retentionDays = retentionDays;
    }

    public Call begin(String serviceId, Integer version, String channel, String subjectId, String toolName) {
        Call call = new Call(serviceId, version, channel, subjectId, toolName);
        CURRENT.set(call);
        return call;
    }

    public ToolTestData record(String serviceId, Integer version, String channel, String toolName,
                               Map<String, ?> arguments, Supplier<ToolTestData> work) {
        try (var call = begin(serviceId, version, channel, null, toolName)) {
            call.arguments(arguments);
            try {
                ToolTestData data = work.get();
                call.success(data);
                return data;
            } catch (RuntimeException e) {
                call.failure(e);
                throw e;
            }
        }
    }

    public static void sql(String sql) {
        Call call = CURRENT.get();
        if (call != null) {
            call.appendSql(sql);
        }
    }

    public static void passed() {
        Call call = CURRENT.get();
        if (call != null && call.reason == null) {
            call.guardrail = "PASSED";
        }
    }

    public static void blocked(String status, String reason) {
        Call call = CURRENT.get();
        if (call != null && call.reason == null) {
            call.guardrail = status;
            call.reason = limit(reason, 512);
        }
    }

    public static void batchStepFailed(ToolExecuteException failure) {
        Call call = CURRENT.get();
        if (call != null) {
            call.captureGuardrail(failure);
            if (call.reason != null && call.batchGuardrailError == null) {
                call.batchGuardrailError = failure.getToolError().name();
            }
        }
    }

    public static void cacheHit(String level) {
        Call call = CURRENT.get();
        if (call != null) {
            call.cache = level;
            call.guardrail = "CACHED";
        }
    }

    @Scheduled(fixedDelayString = "${dati.mcp.audit.flush-interval-ms:1000}")
    synchronized void flush() {
        long overflow = overflowed.sumThenReset();
        if (overflow > 0) {
            log.warn("Spooled {} MCP audit events because the queue was full", overflow);
        }
        flushBatch();
    }

    @PreDestroy
    synchronized void shutdown() {
        flush();
        while (flushBatch()) {
        }
    }

    private boolean flushBatch() {
        var rows = new ArrayList<McpAuditEvent>(BATCH_SIZE);
        for (int i = 0; i < BATCH_SIZE; i++) {
            var row = queue.poll();
            if (row == null) {
                break;
            }
            capacity.release();
            rows.add(row);
        }
        if (rows.isEmpty()) {
            try {
                store.replayPending();
            } catch (RuntimeException e) {
                log.warn("Could not replay pending MCP audit events: {}", describe(e), e);
            }
            return false;
        }
        try {
            store.insert(rows);
        } catch (RuntimeException e) {
            log.warn("Could not write {} MCP audit events: {}", rows.size(), describe(e), e);
        }
        return rows.size() == BATCH_SIZE;
    }

    private static String describe(Throwable error) {
        Throwable cause = error.getCause();
        String message = error.getClass().getSimpleName() + ": " + error.getMessage();
        return cause == null ? message : message + " (cause: " + cause + ")";
    }

    @Scheduled(cron = "0 30 3 * * *", zone = "UTC")
    void cleanup() {
        Instant cutoff = Instant.now().minus(retentionDays, ChronoUnit.DAYS);
        store.deleteBefore(cutoff);
        spool.deleteRejectedBefore(LogSpool.AUDIT, cutoff);
    }

    private static String limit(String text, int max) {
        if (text == null || text.length() <= max) {
            return text;
        }
        return text.substring(0, Character.isHighSurrogate(text.charAt(max - 1)) ? max - 1 : max);
    }

    public final class Call implements AutoCloseable {
        private final Call previous = CURRENT.get();
        private final Instant startedAt = Instant.now();
        private final long start = System.nanoTime();
        private final String serviceId;
        private final Integer version;
        private final String channel;
        private final String principalType;
        private final String principalId;
        private final String clientIp;
        private final String peerIp;
        private String subjectId;
        private String name;
        private String sql;
        private String cache = "NONE";
        private String guardrail = "NOT_APPLICABLE";
        private String reason;
        private String arguments;
        private String error = "INTERNAL_ERROR";
        private String message;
        private String batchGuardrailError;
        private Long returned;
        private boolean truncated;

        private Call(String serviceId, Integer version, String channel, String subjectId, String name) {
            this.serviceId = serviceId;
            this.version = version;
            this.channel = channel;
            this.subjectId = subjectId;
            this.name = McpAuditStore.toolName(name);
            var user = RequestContext.getUser();
            if (RequestContext.isServiceKeyCall()) {
                principalType = "SERVICE_KEY";
                principalId = serviceId;
            } else if (user == null) {
                principalType = "UNAUTHENTICATED";
                principalId = null;
            } else if (RequestContext.isPersonalMcpCall()) {
                principalType = "PERSONAL_OAUTH";
                principalId = user.getId();
            } else if (user.getApiKeyId() == null) {
                principalType = "USER_JWT";
                principalId = user.getId();
            } else {
                principalType = "API_KEY";
                principalId = user.getApiKeyId();
            }
            var clientCall = RequestContext.clientCall();
            clientIp = clientCall == null ? null : clientCall.clientIp();
            peerIp = clientCall == null ? null : clientCall.peerIp();
        }

        public void tool(String name) {
            this.name = McpAuditStore.toolName(name);
        }

        public void arguments(Map<String, ?> values) {
            arguments = values == null ? null : limit(JsonUtils.toJson(values), ARGUMENTS_LIMIT);
        }

        public void failure(String error, String message) {
            this.error = error;
            message(message);
        }

        public void failure(RuntimeException failure) {
            if (failure instanceof ToolExecuteException e) {
                error = e.getToolError().name();
                captureGuardrail(e);
            } else if (failure instanceof DatiException e) {
                error = e.getCode().getCode();
            }
            message(failure.getMessage());
        }

        /** Keeps the first failure message: later ones describe consequences of it. */
        private void message(String text) {
            if (message == null && text != null && !text.isBlank()) {
                message = limit(text, MESSAGE_LIMIT);
            }
        }

        private void captureGuardrail(ToolExecuteException failure) {
            switch (failure.getToolError()) {
                case SQL_POLICY_VIOLATION, JOIN_REPEATS_VALUES -> blocked("BLOCKED_AST", failure.getMessage());
                case SCOPE_VIOLATION, ROW_PERMISSION_DENIED, SENSITIVE_COLUMN, USER_RESTRICTED_DATA ->
                    blocked("BLOCKED_SCOPE", failure.getMessage());
                case SCAN_LIMIT_EXCEEDED -> blocked("BLOCKED_EXPLAIN", failure.getMessage());
                default -> { }
            }
        }

        public void success(ToolTestData data) {
            error = null;
            summarize(data, sql == null);
        }

        private void summarize(ToolTestData data, boolean includeSql) {
            switch (data) {
                case SqlExecution execution -> {
                    if (includeSql) {
                        appendSql(execution.executedSql());
                    }
                    for (var result : execution.results() == null ? java.util.List.<StatementResult>of() : execution.results()) {
                        if (!result.success()) {
                            error = "SQL_EXECUTION_ERROR";
                            message(result.errorMessage());
                        } else if (result instanceof StatementResult.SelectResult select) {
                            returned = (returned == null ? 0L : returned) + select.returnedRows();
                            truncated |= select.truncated();
                        }
                    }
                }
                case MetricExecution metric -> {
                    if (metric.metric() != null) {
                        subjectId = metric.metric().subjectId();
                    }
                    summarize(metric.execution(), includeSql);
                }
                case BatchExecution batch -> {
                    for (var step : batch.steps()) {
                        if (!step.success()) {
                            error = "SQL_EXECUTION_ERROR";
                            message(step.error());
                        }
                        summarize(step.execution(), includeSql);
                    }
                    if (batchGuardrailError != null) {
                        error = batchGuardrailError;
                    }
                }
                case SampleData sample -> {
                    returned = (long) sample.rows().size();
                    truncated = sample.truncated();
                }
                case MetadataUpdateData update -> update.results().stream()
                    .filter(result -> !result.success())
                    .findFirst()
                    .ifPresent(result -> {
                        error = result.error() == null || result.error().errorCategory() == null
                            ? "METADATA_UPDATE_FAILED" : result.error().errorCategory();
                        message(result.error() == null ? null : result.error().message());
                    });
                case null, default -> { }
            }
        }

        private void appendSql(String statement) {
            if (statement == null || (sql != null && sql.length() >= SQL_LIMIT - 1)) {
                return;
            }
            String prefix = sql == null ? "" : sql + ";\n";
            sql = prefix + limit(statement, SQL_LIMIT - prefix.length());
        }

        @Override
        public void close() {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
            String id = UUID.randomUUID().toString();
            McpAuditEvent event = new McpAuditEvent(id, id, serviceId, subjectId, principalType, principalId,
                clientIp, peerIp, channel, version, name, arguments, sql,
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start),
                null, returned, truncated, cache, guardrail, reason, error == null ? "SUCCESS" : "ERROR", error,
                message, startedAt);
            if (!capacity.tryAcquire()) {
                overflowed.increment();
                try {
                    spool.append(LogSpool.AUDIT, List.of(event));
                } catch (RuntimeException e) {
                    log.error("Could not spool MCP audit event {} because the queue was full: {}", id, e.getMessage());
                }
                return;
            }
            queue.add(event);
        }
    }
}
