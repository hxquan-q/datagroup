package com.dati.mcp.audit;

import com.dati.common.ColumnText;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Repository
@Slf4j
public class McpAuditStore {
    private static final int REPLAY_BATCH_SIZE = 256;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate writes;
    private final LogSpool spool;

    public McpAuditStore(JdbcTemplate jdbc, PlatformTransactionManager transactions, LogSpool spool) {
        this.jdbc = jdbc;
        this.writes = new TransactionTemplate(transactions);
        writes.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.spool = spool;
    }

    void insert(List<McpAuditEvent> rows) {
        if (rows.isEmpty()) {
            replayPending();
            return;
        }
        List<McpAuditEvent> unwritten = write(rows);
        if (!unwritten.isEmpty()) {
            spool.append(LogSpool.AUDIT, unwritten);
            log.warn("Spooled {} MCP audit records because the database is unavailable", unwritten.size());
            return;
        }
        spool.clearReplayWait(LogSpool.AUDIT);
        try {
            replayPending();
        } catch (RuntimeException e) {
            log.error("Wrote {} MCP audit records but could not replay the pending audit spool: {}",
                rows.size(), describe(e), e);
        }
    }

    void replayPending() {
        spool.replay(LogSpool.AUDIT, McpAuditEvent.class, REPLAY_BATCH_SIZE, this::write);
    }

    /**
     * Writes one batch, falling back to single-row writes when the batch was refused. Rows the database
     * refuses on their own are appended to the rejected file. When every row fails with an error that is
     * neither a row refusal nor a known database failure, the whole batch is returned as unwritten so it is
     * spooled instead of rejected. Returns rows left unwritten because the database was unreachable.
     */
    private List<McpAuditEvent> write(List<McpAuditEvent> rows) {
        try {
            writes.executeWithoutResult(status -> insertBatch(rows));
            return List.of();
        } catch (RuntimeException e) {
            if (LogSpool.databaseUnavailable(e)) {
                return rows;
            }
            return retryRows(rows);
        }
    }

    private List<McpAuditEvent> retryRows(List<McpAuditEvent> rows) {
        List<McpAuditEvent> rejected = new ArrayList<>();
        boolean allRowRefusals = true;
        for (int i = 0; i < rows.size(); i++) {
            McpAuditEvent row = rows.get(i);
            try {
                writes.executeWithoutResult(status -> insertBatch(List.of(row)));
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

    private void writeRejected(List<McpAuditEvent> rows, List<McpAuditEvent> rejected) {
        if (rejected.isEmpty()) {
            return;
        }
        spool.reject(LogSpool.AUDIT, rejected);
        log.error("Rejected {} of {} MCP audit records after retrying each row", rejected.size(), rows.size());
    }

    private static String describe(Throwable error) {
        Throwable cause = error.getCause();
        String message = error.getClass().getSimpleName() + ": " + error.getMessage();
        return cause == null ? message : message + " (cause: " + cause + ")";
    }

    private void insertBatch(List<McpAuditEvent> rows) {
        jdbc.batchUpdate("""
            insert into mcp_audit_log (id, trace_id, service_id, subject_id, principal_type, principal_id,
                channel, snapshot_version, tool_name, generated_sql, duration_ms, scanned_rows, returned_rows,
                truncated, cache_level, guardrail_status, guardrail_reason, status, error_code, created_at,
                arguments, error_message, client_ip, peer_ip)
            values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """, rows, rows.size(), (ps, row) -> {
                ps.setString(1, ColumnText.fit(row.id(), 36));
                ps.setString(2, ColumnText.fit(row.traceId(), 64));
                ps.setString(3, ColumnText.fit(row.serviceId(), 36));
                ps.setString(4, ColumnText.fit(row.subjectId(), 36));
                ps.setString(5, ColumnText.fit(row.principalType(), 16));
                ps.setString(6, ColumnText.fit(row.principalId(), 128));
                ps.setString(7, ColumnText.fit(row.channel(), 24));
                ps.setObject(8, row.snapshotVersion(), java.sql.Types.INTEGER);
                ps.setString(9, toolName(row.toolName()));
                ps.setString(10, ColumnText.fit(row.generatedSql(), 8192));
                ps.setLong(11, row.durationMs());
                ps.setObject(12, row.scannedRows(), java.sql.Types.BIGINT);
                ps.setObject(13, row.returnedRows(), java.sql.Types.BIGINT);
                ps.setBoolean(14, row.truncated());
                ps.setString(15, ColumnText.fit(row.cacheLevel(), 8));
                ps.setString(16, ColumnText.fit(row.guardrailStatus(), 64));
                ps.setString(17, ColumnText.fit(row.guardrailReason(), 512));
                ps.setString(18, ColumnText.fit(row.status(), 16));
                ps.setString(19, ColumnText.fit(row.errorCode(), 64));
                ps.setTimestamp(20, Timestamp.from(row.createdAt()));
                ps.setString(21, ColumnText.fit(row.arguments(), 8192));
                ps.setString(22, ColumnText.fit(row.errorMessage(), 1024));
                ps.setString(23, ColumnText.fit(row.clientIp(), 45));
                ps.setString(24, ColumnText.fit(row.peerIp(), 45));
            });
    }

    static String toolName(String name) {
        return ColumnText.fitWithoutControls(name, 128);
    }

    void deleteBefore(Instant cutoff) {
        jdbc.update("delete from mcp_audit_log where created_at < ?", Timestamp.from(cutoff));
    }

    Page<McpAuditEvent> list(String service, String tool, String status, Instant from, Instant to, Pageable page) {
        StringBuilder where = new StringBuilder(" from mcp_audit_log where service_id = ?");
        var params = new ArrayList<Object>();
        params.add(service);
        addFilter(where, params, " and tool_name = ?", toolName(tool));
        addFilter(where, params, " and status = ?", status);
        addFilter(where, params, " and created_at >= ?", from == null ? null : Timestamp.from(from));
        addFilter(where, params, " and created_at < ?", to == null ? null : Timestamp.from(to));
        Long total = jdbc.queryForObject("select count(*)" + where, Long.class, params.toArray());
        params.add(page.getPageSize());
        params.add(page.getOffset());
        var rows = jdbc.query("select *" + where + " order by created_at desc, id desc limit ? offset ?",
            (rs, n) -> new McpAuditEvent(rs.getString("id"), rs.getString("trace_id"), rs.getString("service_id"),
                rs.getString("subject_id"), rs.getString("principal_type"), rs.getString("principal_id"),
                rs.getString("client_ip"), rs.getString("peer_ip"), rs.getString("channel"),
                rs.getObject("snapshot_version", Integer.class), rs.getString("tool_name"),
                rs.getString("arguments"), rs.getString("generated_sql"), rs.getLong("duration_ms"),
                rs.getObject("scanned_rows", Long.class), rs.getObject("returned_rows", Long.class),
                rs.getBoolean("truncated"), rs.getString("cache_level"), rs.getString("guardrail_status"),
                rs.getString("guardrail_reason"), rs.getString("status"), rs.getString("error_code"),
                rs.getString("error_message"), rs.getTimestamp("created_at").toInstant()), params.toArray());
        return new PageImpl<>(rows, page, total);
    }

    private static void addFilter(StringBuilder where, List<Object> params, String predicate, Object value) {
        if (value != null) {
            where.append(predicate);
            params.add(value);
        }
    }
}
