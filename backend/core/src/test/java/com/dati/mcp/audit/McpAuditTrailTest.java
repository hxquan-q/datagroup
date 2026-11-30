package com.dati.mcp.audit;

import com.dati.mcp.server.pojo.SqlExecution;
import com.dati.mcp.server.pojo.StatementResult;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class McpAuditTrailTest {
    @Test
    void capturesBoundedSqlAndCountsWithoutWritingOnTheCaller() {
        var store = mock(McpAuditStore.class);
        var trail = new McpAuditTrail(store, 30);
        try (var call = trail.begin("service", 4, "MCP_HTTP", "subject", "query_metric")) {
            McpAuditTrail.sql("select " + "a".repeat(9000));
            McpAuditTrail.passed();
            call.success(new SqlExecution("select x", List.of(
                    StatementResult.select(List.of("x"), List.of(List.of(1)), true)), null));
        }
        verifyNoInteractions(store);

        trail.flush();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<McpAuditEvent>> rows = ArgumentCaptor.forClass(List.class);
        verify(store).insert(rows.capture());
        assertThat(rows.getValue()).singleElement().satisfies(row -> {
            assertThat(row.snapshotVersion()).isEqualTo(4);
            assertThat(row.generatedSql()).hasSize(8192);
            assertThat(row.returnedRows()).isEqualTo(1);
            assertThat(row.truncated()).isTrue();
            assertThat(row.guardrailStatus()).isEqualTo("PASSED");
            assertThat(row.status()).isEqualTo("SUCCESS");
        });
    }
}
