package com.dati.mcp.audit;

import com.dati.common.JsonUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("McpAuditStore tests")
class McpAuditStoreTest {

    @TempDir
    Path spoolDir;

    private LogSpool spool;

    @BeforeEach
    void setUp() {
        spool = new LogSpool(spoolDir.toString());
    }

    @Test
    void retriesEachRowAfterRollingBackARejectedBatch() throws Exception {
        var jdbc = mock(JdbcTemplate.class);
        var transactions = mock(PlatformTransactionManager.class);
        when(transactions.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
        var store = new McpAuditStore(jdbc, transactions, spool);
        var good = event("good");
        var bad = event("bad");
        when(jdbc.batchUpdate(anyString(), eq(List.of(bad, good)), anyInt(), any()))
            .thenThrow(new DataIntegrityViolationException("rejected"));
        when(jdbc.batchUpdate(anyString(), eq(List.of(bad)), anyInt(), any()))
            .thenThrow(new DataIntegrityViolationException("rejected"));

        store.insert(List.of(bad, good));

        verify(jdbc).batchUpdate(anyString(), eq(List.of(good)), eq(1), any());
        verify(transactions).commit(any());
        List<String> rejected = Files.readAllLines(spoolDir.resolve("audit.rejected.jsonl"));
        assertThat(rejected).hasSize(1);
        assertThat(JsonUtils.fromJson(rejected.getFirst(), McpAuditEvent.class).id()).isEqualTo("bad");
    }

    @Test
    void spoolsWholeBatchWhenDatabaseIsUnavailableAndReplaysAfterRecovery() throws Exception {
        var jdbc = mock(JdbcTemplate.class);
        var transactions = mock(PlatformTransactionManager.class);
        when(transactions.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
        var store = new McpAuditStore(jdbc, transactions, spool);
        var first = event("first");
        var second = event("second");
        when(jdbc.batchUpdate(anyString(), eq(List.of(first, second)), eq(2), any()))
            .thenThrow(new CannotCreateTransactionException("database unavailable"))
            .thenReturn(new int[0][]);

        store.insert(List.of(first, second));

        List<String> spooled = Files.readAllLines(spoolDir.resolve("audit.jsonl"));
        assertThat(spooled).hasSize(2);
        assertThat(spooled).extracting(line -> JsonUtils.fromJson(line, McpAuditEvent.class).id())
            .containsExactly("first", "second");

        store.insert(List.of());

        verify(jdbc, times(2)).batchUpdate(anyString(), eq(List.of(first, second)), eq(2), any());
        assertThat(spoolDir.resolve("audit.jsonl")).doesNotExist();
        assertThat(spoolDir.resolve("audit.replaying")).doesNotExist();
    }

    @Test
    void treatsDuplicateRowsAsAlreadyWrittenWhenReplaying() throws Exception {
        var jdbc = mock(JdbcTemplate.class);
        var transactions = mock(PlatformTransactionManager.class);
        when(transactions.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
        var store = new McpAuditStore(jdbc, transactions, spool);
        var duplicate = event("duplicate");
        when(jdbc.batchUpdate(anyString(), eq(List.of(duplicate)), anyInt(), any()))
            .thenThrow(new DuplicateKeyException("duplicate key"));

        spool.append(LogSpool.AUDIT, List.of(duplicate));
        store.insert(List.of());

        verify(jdbc, times(2)).batchUpdate(anyString(), eq(List.of(duplicate)), eq(1), any());
        assertThat(spoolDir.resolve("audit.jsonl")).doesNotExist();
        assertThat(spoolDir.resolve("audit.rejected.jsonl")).doesNotExist();
    }

    @Test
    void replaysPendingFileAfterSuccessfulWrite() throws Exception {
        var jdbc = mock(JdbcTemplate.class);
        var transactions = mock(PlatformTransactionManager.class);
        when(transactions.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
        var store = new McpAuditStore(jdbc, transactions, spool);
        var pending = event("pending");
        var fresh = event("fresh");
        spool.append(LogSpool.AUDIT, List.of(pending));

        store.insert(List.of(fresh));

        verify(jdbc).batchUpdate(anyString(), eq(List.of(fresh)), eq(1), any());
        verify(jdbc).batchUpdate(anyString(), eq(List.of(pending)), eq(1), any());
        assertThat(spoolDir.resolve("audit.jsonl")).doesNotExist();
    }

    @Test
    void writesRejectedRowsBeforeReturningRemainingRowsWhenConnectionDrops() throws Exception {
        var jdbc = mock(JdbcTemplate.class);
        var transactions = mock(PlatformTransactionManager.class);
        when(transactions.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
        var store = new McpAuditStore(jdbc, transactions, spool);
        var bad = event("bad");
        var down = event("down");
        when(jdbc.batchUpdate(anyString(), eq(List.of(bad, down)), anyInt(), any()))
            .thenThrow(new DataIntegrityViolationException("rejected"));
        when(jdbc.batchUpdate(anyString(), eq(List.of(bad)), anyInt(), any()))
            .thenThrow(new DataIntegrityViolationException("bad row"));
        when(jdbc.batchUpdate(anyString(), eq(List.of(down)), anyInt(), any()))
            .thenThrow(new CannotCreateTransactionException("database unavailable"));

        store.insert(List.of(bad, down));

        List<String> rejected = Files.readAllLines(spoolDir.resolve("audit.rejected.jsonl"));
        assertThat(rejected).hasSize(1);
        assertThat(JsonUtils.fromJson(rejected.getFirst(), McpAuditEvent.class).id()).isEqualTo("bad");
        List<String> pending = Files.readAllLines(spoolDir.resolve("audit.jsonl"));
        assertThat(pending).hasSize(1);
        assertThat(JsonUtils.fromJson(pending.getFirst(), McpAuditEvent.class).id()).isEqualTo("down");
    }

    @Test
    void spoolsWholeBatchWhenEveryRowFailsDuringRetry() throws Exception {
        var jdbc = mock(JdbcTemplate.class);
        var transactions = mock(PlatformTransactionManager.class);
        when(transactions.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
        var store = new McpAuditStore(jdbc, transactions, spool);
        var first = event("first");
        var second = event("second");
        when(jdbc.batchUpdate(anyString(), eq(List.of(first, second)), anyInt(), any()))
            .thenThrow(new DataIntegrityViolationException("rejected"))
            .thenReturn(new int[0][]);
        when(jdbc.batchUpdate(anyString(), eq(List.of(first)), eq(1), any()))
            .thenThrow(new IllegalStateException("unrecognised write failure"));
        when(jdbc.batchUpdate(anyString(), eq(List.of(second)), eq(1), any()))
            .thenThrow(new IllegalStateException("unrecognised write failure"));

        store.insert(List.of(first, second));

        assertThat(spoolDir.resolve("audit.rejected.jsonl")).doesNotExist();
        List<String> pending = Files.readAllLines(spoolDir.resolve("audit.jsonl"));
        assertThat(pending).extracting(line -> JsonUtils.fromJson(line, McpAuditEvent.class).id())
            .containsExactly("first", "second");

        store.insert(List.of());

        verify(jdbc, times(2)).batchUpdate(anyString(), eq(List.of(first, second)), eq(2), any());
        assertThat(spoolDir.resolve("audit.jsonl")).doesNotExist();
        assertThat(spoolDir.resolve("audit.replaying")).doesNotExist();
        assertThat(spoolDir.resolve("audit.rejected.jsonl")).doesNotExist();
    }

    @Test
    void normalizesToolNamesWithoutSplittingUnicode() {
        assertThat(McpAuditStore.toolName("  a" + (char) 0 + "é".repeat(124) + "😀more  "))
            .isEqualTo("  a" + "é".repeat(124));
    }

    @Test
    void preservesExactToolNameWhitespaceWhileRemovingControls() {
        assertThat(McpAuditStore.toolName(" foo ")).isEqualTo(" foo ");
        assertThat(McpAuditStore.toolName(" foo\t\n" + (char) 0x85 + " ")).isEqualTo(" foo ");
        assertThat(McpAuditStore.toolName("foo")).isEqualTo("foo");
    }

    private static McpAuditEvent event(String id) {
        return new McpAuditEvent(id, id, "svc", null, "USER_JWT", "u", "10.0.0.1", "10.0.0.2", "MCP_HTTP", 1,
            "invoke", null, null, 1, null, null, false, "NONE", "NOT_APPLICABLE", null, "SUCCESS", null, null,
            Instant.EPOCH);
    }
}
