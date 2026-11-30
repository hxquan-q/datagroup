package com.dati.mcp.audit;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.ArrayList;

@Repository
public class McpAuditStore {
    private final JdbcTemplate jdbc;

    public McpAuditStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    void insert(List<McpAuditEvent> rows) {
        jdbc.batchUpdate("""
            insert into mcp_audit_log (id, trace_id, service_id, subject_id, principal_type, principal_id,
                channel, snapshot_version, tool_name, generated_sql, duration_ms, scanned_rows, returned_rows,
                truncated, cache_level, guardrail_status, guardrail_reason, status, error_code, created_at)
            values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """, rows, rows.size(), (ps, row) -> {
                ps.setString(1, row.id());
                ps.setString(2, row.traceId());
                ps.setString(3, row.serviceId());
                ps.setString(4, row.subjectId());
                ps.setString(5, row.principalType());
                ps.setString(6, row.principalId());
                ps.setString(7, row.channel());
                ps.setObject(8, row.snapshotVersion(), java.sql.Types.INTEGER);
                ps.setString(9, row.toolName());
                ps.setString(10, row.generatedSql());
                ps.setLong(11, row.durationMs());
                ps.setObject(12, row.scannedRows(), java.sql.Types.BIGINT);
                ps.setObject(13, row.returnedRows(), java.sql.Types.BIGINT);
                ps.setBoolean(14, row.truncated());
                ps.setString(15, row.cacheLevel());
                ps.setString(16, row.guardrailStatus());
                ps.setString(17, row.guardrailReason());
                ps.setString(18, row.status());
                ps.setString(19, row.errorCode());
                ps.setTimestamp(20, Timestamp.from(row.createdAt()));
            });
    }

    void deleteBefore(Instant cutoff) {
        jdbc.update("delete from mcp_audit_log where created_at < ?", Timestamp.from(cutoff));
    }

    Page<McpAuditEvent> list(String service, String tool, String status, Instant from, Instant to, Pageable page) {
        StringBuilder where = new StringBuilder(" from mcp_audit_log where service_id = ?");
        var params = new ArrayList<Object>();
        params.add(service);
        addFilter(where, params, " and tool_name = ?", tool);
        addFilter(where, params, " and status = ?", status);
        addFilter(where, params, " and created_at >= ?", from == null ? null : Timestamp.from(from));
        addFilter(where, params, " and created_at < ?", to == null ? null : Timestamp.from(to));
        Long total = jdbc.queryForObject("select count(*)" + where, Long.class, params.toArray());
        params.add(page.getPageSize());
        params.add(page.getOffset());
        var rows = jdbc.query("select *" + where + " order by created_at desc, id desc limit ? offset ?",
            (rs, n) -> new McpAuditEvent(rs.getString("id"), rs.getString("trace_id"), rs.getString("service_id"),
                rs.getString("subject_id"), rs.getString("principal_type"), rs.getString("principal_id"),
                rs.getString("channel"), rs.getObject("snapshot_version", Integer.class), rs.getString("tool_name"),
                rs.getString("generated_sql"), rs.getLong("duration_ms"), rs.getObject("scanned_rows", Long.class),
                rs.getObject("returned_rows", Long.class), rs.getBoolean("truncated"), rs.getString("cache_level"),
                rs.getString("guardrail_status"), rs.getString("guardrail_reason"), rs.getString("status"),
                rs.getString("error_code"), rs.getTimestamp("created_at").toInstant()), params.toArray());
        return new PageImpl<>(rows, page, total);
    }

    private static void addFilter(StringBuilder where, List<Object> params, String predicate, Object value) {
        if (value != null) {
            where.append(predicate);
            params.add(value);
        }
    }
}
