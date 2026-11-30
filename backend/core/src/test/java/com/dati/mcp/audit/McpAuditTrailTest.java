package com.dati.mcp.audit;

import com.dati.mcp.server.pojo.MetadataUpdateData;
import com.dati.mcp.server.pojo.MetadataUpdateResult;
import com.dati.mcp.server.pojo.SqlExecution;
import com.dati.mcp.server.pojo.StatementResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.times;

class McpAuditTrailTest {
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void metadataUpdateWithAnyFailedItemIsAnError(boolean includeSuccess) {
        var store = mock(McpAuditStore.class);
        var trail = new McpAuditTrail(store, 30);
        var failed = new MetadataUpdateResult("table", "missing", false, null, null, null,
            new MetadataUpdateResult.MetadataUpdateError("PARAM_ERROR", "not found"));
        var successful = new MetadataUpdateResult("table", "orders", true, "updated", null, null, null);
        try (var call = trail.begin("service", null, "TOOL_TEST", null, "update_table_info")) {
            call.success(new MetadataUpdateData(includeSuccess ? List.of(successful, failed) : List.of(failed)));
        }
        trail.flush();

        verify(store).insert(org.mockito.ArgumentMatchers.argThat(rows -> rows.size() == 1
            && rows.getFirst().status().equals("ERROR") && rows.getFirst().errorCode().equals("PARAM_ERROR")));
    }

    @Test
    void shutdownDrainsMoreThanOneBatch() {
        var store = mock(McpAuditStore.class);
        var trail = new McpAuditTrail(store, 30);
        for (int i = 0; i < 300; i++) {
            try (var call = trail.begin("service", 4, "MCP_HTTP", null, "tool")) {
                call.success(null);
            }
        }
        verifyNoInteractions(store);

        trail.shutdown();
        trail.flush();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<McpAuditEvent>> batches = ArgumentCaptor.forClass(List.class);
        verify(store, times(2)).insert(batches.capture());
        assertThat(batches.getAllValues()).extracting(List::size).containsExactly(256, 44);
    }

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
