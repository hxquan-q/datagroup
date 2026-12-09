package com.dati.mcp.domain.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.domain.model.param.ExecuteQueryBatchArgs;
import com.dati.mcp.domain.model.param.ExecuteSqlArgs;
import com.dati.mcp.server.pojo.BatchExecution;
import com.dati.mcp.server.pojo.SqlExecution;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ExecuteQueryBatchExecutorTest {

    private ToolExecutionContext ctx(ExecuteQueryBatchArgs args) {
        return new ToolExecutionContext("svc", McpToolType.EXECUTE_QUERY_BATCH, null, args, List.of());
    }

    @Test
    @DisplayName("executes each statement and collects per-step results")
    void executesStatements() {
        ExecuteSqlExecutor delegate = mock(ExecuteSqlExecutor.class);
        when(delegate.execute(any())).thenReturn(mock(SqlExecution.class));
        ExecuteQueryBatchExecutor executor = new ExecuteQueryBatchExecutor(delegate);

        BatchExecution result = (BatchExecution) executor.execute(
            ctx(new ExecuteQueryBatchArgs("ds-1", List.of("SELECT 1", "SELECT 2"), null)));

        assertThat(result.steps()).hasSize(2);
        assertThat(result.steps()).allMatch(BatchExecution.StepResult::success);
    }

    @Test
    @DisplayName("captures step errors without aborting the batch")
    void capturesStepErrors() {
        ExecuteSqlExecutor delegate = mock(ExecuteSqlExecutor.class);
        when(delegate.execute(any()))
            .thenThrow(new ToolExecuteException(ToolError.SQL_EXECUTION_ERROR, "boom"))
            .thenReturn(mock(SqlExecution.class));
        ExecuteQueryBatchExecutor executor = new ExecuteQueryBatchExecutor(delegate);

        BatchExecution result = (BatchExecution) executor.execute(
            ctx(new ExecuteQueryBatchArgs("ds-1", List.of("SELECT bad", "SELECT 1"), null)));

        assertThat(result.steps()).hasSize(2);
        assertThat(result.steps().get(0).success()).isFalse();
        assertThat(result.steps().get(0).error()).contains("boom");
        assertThat(result.steps().get(1).success()).isTrue();
    }

    @Test
    @DisplayName("binds each statement's params to its own ? placeholders")
    void bindsParamsPerStatement() {
        ExecuteSqlExecutor delegate = mock(ExecuteSqlExecutor.class);
        when(delegate.execute(any())).thenReturn(mock(SqlExecution.class));
        ExecuteQueryBatchExecutor executor = new ExecuteQueryBatchExecutor(delegate);

        executor.execute(ctx(new ExecuteQueryBatchArgs("ds-1",
            List.of("SELECT * FROM t_mo WHERE FBillNo = ?", "SELECT 1", "SELECT * FROM t_pim_test WHERE FResult = ? AND FOrgID = ?"),
            Arrays.asList(List.of("85260824001-1"), null, Arrays.asList("NG", 1)))));

        ArgumentCaptor<ToolExecutionContext> steps = ArgumentCaptor.forClass(ToolExecutionContext.class);
        verify(delegate, times(3)).execute(steps.capture());
        assertThat(steps.getAllValues()).extracting(step -> step.args(ExecuteSqlArgs.class).params())
            .containsExactly(List.of("85260824001-1"), null, List.of("NG", 1));
    }

    @Test
    @DisplayName("rejects params that do not line up with the statements")
    void rejectsMisalignedParams() {
        ExecuteSqlExecutor delegate = mock(ExecuteSqlExecutor.class);
        ExecuteQueryBatchExecutor executor = new ExecuteQueryBatchExecutor(delegate);

        for (List<List<Object>> params : List.of(List.<List<Object>>of(List.of(1)), List.<List<Object>>of())) {
            assertThatThrownBy(() -> executor.execute(ctx(new ExecuteQueryBatchArgs("ds-1",
                List.of("SELECT ?", "SELECT 1"), params))))
                .isInstanceOfSatisfying(ToolExecuteException.class,
                    e -> assertThat(e.getToolError()).isEqualTo(ToolError.PARAM_INVALID))
                .hasMessageContaining("params must have one entry per statement");
        }
        verify(delegate, never()).execute(any());
    }
}
