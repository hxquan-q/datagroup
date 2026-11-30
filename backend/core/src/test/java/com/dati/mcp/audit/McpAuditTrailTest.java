package com.dati.mcp.audit;

import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.domain.model.param.ExecuteQueryBatchArgs;
import com.dati.mcp.domain.service.ExecuteQueryBatchExecutor;
import com.dati.mcp.domain.service.ExecuteSqlExecutor;
import com.dati.mcp.domain.service.ToolExecuteException;
import com.dati.mcp.domain.service.ToolExecutionContext;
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
    @Test
    void batchReportsScopeRejectionEvenWhenOtherStepsPass() {
        var store = mock(McpAuditStore.class);
        var trail = new McpAuditTrail(store, 30);
        var delegate = mock(ExecuteSqlExecutor.class);
        org.mockito.Mockito.when(delegate.execute(org.mockito.ArgumentMatchers.any()))
            .thenAnswer(invocation -> {
                McpAuditTrail.passed();
                return new SqlExecution("select 1", List.of(), null);
            })
            .thenThrow(new ToolExecuteException(ToolError.SCOPE_VIOLATION, "outside published scope"))
            .thenAnswer(invocation -> {
                McpAuditTrail.passed();
                return new SqlExecution("select 2", List.of(), null);
            });
        var ctx = new ToolExecutionContext("service", McpToolType.EXECUTE_QUERY_BATCH, null,
            new ExecuteQueryBatchArgs("source", List.of("select 1", "select restricted", "select 2")), List.of());
        trail.record("service", 3, "MCP_HTTP", "execute_query_batch", () -> new ExecuteQueryBatchExecutor(delegate).execute(ctx));
        trail.flush();

        verify(store).insert(org.mockito.ArgumentMatchers.argThat(rows -> rows.size() == 1
            && rows.getFirst().status().equals("ERROR") && rows.getFirst().errorCode().equals("SCOPE_VIOLATION")
            && rows.getFirst().guardrailStatus().equals("BLOCKED_SCOPE")
            && rows.getFirst().guardrailReason().equals("outside published scope")));
    }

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
