package com.dati.mcp.audit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("LogSpool tests")
class LogSpoolTest {

    @TempDir
    Path spoolDir;

    private LogSpool spool;

    @BeforeEach
    void setUp() {
        spool = new LogSpool(spoolDir.toString());
    }

    @Test
    @DisplayName("replays appended rows in order and removes the pending file")
    void replaysRowsInOrder() {
        var first = event("first");
        var second = event("second");
        spool.append(LogSpool.AUDIT, List.of(first, second));

        var written = new ArrayList<McpAuditEvent>();
        boolean drained = spool.replay(LogSpool.AUDIT, McpAuditEvent.class, 10, rows -> {
            written.addAll(rows);
            return List.of();
        });

        assertThat(drained).isTrue();
        assertThat(written).containsExactly(first, second);
        assertThat(spoolDir.resolve("audit.jsonl")).doesNotExist();
        assertThat(spoolDir.resolve("audit.replaying")).doesNotExist();
    }

    @Test
    @DisplayName("keeps unwritten rows when the database is unavailable and replays them on the next call")
    void keepsUnwrittenRowsWhenUnavailable() {
        spool.append(LogSpool.AUDIT, List.of(event("one"), event("two"), event("three")));
        var written = new ArrayList<String>();

        boolean drained = spool.replay(LogSpool.AUDIT, McpAuditEvent.class, 2, rows -> {
            written.add(rows.getFirst().id());
            return rows.size() > 1 ? rows.subList(1, rows.size()) : List.of();
        });

        assertThat(drained).isFalse();
        assertThat(written).containsExactly("one");
        assertThat(spoolDir.resolve("audit.replaying")).exists();
        assertThat(spoolDir.resolve("audit.jsonl")).doesNotExist();

        List<McpAuditEvent> retried = new ArrayList<>();
        boolean retriedAll = spool.replay(LogSpool.AUDIT, McpAuditEvent.class, 10, rows -> {
            retried.addAll(rows);
            return List.of();
        });
        assertThat(retriedAll).isTrue();
        assertThat(retried).extracting(McpAuditEvent::id).containsExactly("two", "three");
        assertThat(spoolDir.resolve("audit.replaying")).doesNotExist();
    }

    @Test
    @DisplayName("moves an unreadable line to the rejected file and continues with valid rows")
    void rejectsUnreadableLines() throws IOException {
        Files.writeString(spoolDir.resolve("audit.jsonl"), "{\"not\":\"an event\"\n" + eventJson("valid") + "\n");

        var written = new ArrayList<McpAuditEvent>();
        boolean drained = spool.replay(LogSpool.AUDIT, McpAuditEvent.class, 10, rows -> {
            written.addAll(rows);
            return List.of();
        });

        assertThat(drained).isTrue();
        assertThat(written).extracting(McpAuditEvent::id).containsExactly("valid");
        assertThat(Files.readAllLines(spoolDir.resolve("audit.rejected.jsonl")))
            .containsExactly("{\"not\":\"an event\"");
    }

    @Test
    @DisplayName("deletes only rejected files older than the cutoff")
    void deletesExpiredRejectedFiles() throws IOException {
        Path old = spoolDir.resolve("audit.rejected.jsonl");
        Path recent = spoolDir.resolve("invocation.rejected.jsonl");
        Files.writeString(old, "old\n");
        Files.writeString(recent, "recent\n");
        Instant cutoff = Instant.parse("2026-12-01T00:00:00Z");
        Files.setLastModifiedTime(old, FileTime.from(Instant.parse("2026-11-01T00:00:00Z")));
        Files.setLastModifiedTime(recent, FileTime.from(Instant.parse("2026-12-10T00:00:00Z")));

        int deleted = spool.deleteRejectedBefore(LogSpool.AUDIT, cutoff);

        assertThat(deleted).isEqualTo(1);
        assertThat(old).doesNotExist();
        assertThat(recent).exists();
    }

    private static String eventJson(String id) {
        return com.dati.common.JsonUtils.toJson(event(id));
    }

    private static McpAuditEvent event(String id) {
        return new McpAuditEvent(id, id, "svc", null, "USER_JWT", "u", "10.0.0.1", "10.0.0.2", "MCP_HTTP", 1,
            "invoke", null, null, 1, null, null, false, "NONE", "NOT_APPLICABLE", null, "SUCCESS", null, null,
            Instant.EPOCH);
    }
}
