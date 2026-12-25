package com.dati.mcp.audit;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class McpAuditStoreTest {
    @Test
    void retriesEachRowAfterRollingBackARejectedBatch() {
        var jdbc = mock(JdbcTemplate.class);
        var transactions = mock(PlatformTransactionManager.class);
        when(transactions.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
        var store = new McpAuditStore(jdbc, transactions);
        var good = event("good");
        var bad = event("bad");
        when(jdbc.batchUpdate(anyString(), eq(List.of(bad, good)), anyInt(), any()))
            .thenThrow(new DataIntegrityViolationException("rejected"));
        when(jdbc.batchUpdate(anyString(), eq(List.of(bad)), anyInt(), any()))
            .thenThrow(new DataIntegrityViolationException("rejected"));

        store.insert(List.of(bad, good));

        verify(jdbc).batchUpdate(anyString(), eq(List.of(good)), eq(1), any());
        verify(transactions).commit(any());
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
