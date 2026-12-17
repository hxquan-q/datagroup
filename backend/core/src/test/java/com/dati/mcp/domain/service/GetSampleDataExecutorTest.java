package com.dati.mcp.domain.service;

import com.dati.datasource.domain.model.DataSource;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.db.DbType;
import com.dati.db.execution.QueryExecutionPipeline;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.ToolConfig;
import com.dati.mcp.domain.model.param.GetSampleDataArgs;
import com.dati.mcp.server.pojo.SampleData;
import com.dati.mcp.server.pojo.StatementResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("GetSampleDataExecutor validation tests")
class GetSampleDataExecutorTest {

    @Test
    @DisplayName("rejects injected identifiers before touching the database")
    void rejectsInjectedIdentifiers() {
        DataSourceService dsService = mock(DataSourceService.class);
        GetSampleDataExecutor executor = new GetSampleDataExecutor(null, dsService, null);
        ToolExecutionContext ctx = new ToolExecutionContext(
            "svc-1", McpToolType.GET_SAMPLE_DATA, new ToolConfig.QueryMetricConfig(),
            new GetSampleDataArgs("ds-1", "t_mo; DROP TABLE t_mo", List.of(), 5),
            List.of(), List.of(), List.of());
        assertThatThrownBy(() -> executor.execute(ctx))
            .isInstanceOf(ToolExecuteException.class);
    }

    @Test
    @DisplayName("rejects datasource that does not exist")
    void rejectsMissingDatasource() {
        DataSourceService dsService = mock(DataSourceService.class);
        when(dsService.getDataSourceInternal("missing")).thenReturn(Optional.empty());
        GetSampleDataExecutor executor = new GetSampleDataExecutor(null, dsService, null);
        ToolExecutionContext ctx = new ToolExecutionContext(
            "svc-1", McpToolType.GET_SAMPLE_DATA, new ToolConfig.QueryMetricConfig(),
            new GetSampleDataArgs("missing", "t_mo", List.of(), 5),
            List.of(), List.of(), List.of());
        assertThatThrownBy(() -> executor.execute(ctx))
            .isInstanceOf(ToolExecuteException.class)
            .hasMessageContaining("Data source not found");
    }

    @Test
    @DisplayName("executes bounded sample preview via executeSample and masks sensitive columns")
    void delegatesToSampleExecutionAndMasksSensitiveColumns() {
        DataSourceService dsService = mock(DataSourceService.class);
        QueryExecutionPipeline pipeline = mock(QueryExecutionPipeline.class);
        DataSource ds = new DataSource();
        ds.setId("ds-1");
        ds.setType(DbType.MYSQL);
        when(dsService.getDataSourceInternal("ds-1")).thenReturn(Optional.of(ds));
        when(pipeline.executeSample(eq(ds), eq("SELECT `id`, `phone` FROM `t_barcode` LIMIT 5"), eq(5), anyInt(), any()))
            .thenReturn(StatementResult.select(List.of("id", "phone"), List.of(List.of(1, "13800138000")), false));

        GetSampleDataExecutor executor = new GetSampleDataExecutor(null, dsService, pipeline);
        ToolExecutionContext ctx = new ToolExecutionContext(
            "svc-1", McpToolType.GET_SAMPLE_DATA, new ToolConfig.QueryMetricConfig(),
            new GetSampleDataArgs("ds-1", "t_barcode", List.of("id", "phone"), 5),
            List.of(), List.of(), List.of());

        SampleData sample = (SampleData) executor.execute(ctx);

        verify(pipeline).executeSample(eq(ds), eq("SELECT `id`, `phone` FROM `t_barcode` LIMIT 5"), eq(5), anyInt(), any());
        assertThat(sample.maskedColumns()).containsExactly("phone");
        assertThat(sample.rows()).singleElement().satisfies(row -> {
            assertThat(row.get(0)).isEqualTo(1);
            assertThat(row.get(1)).isNotEqualTo("13800138000");
        });
    }
}
