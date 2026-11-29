package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.service.McpToolTestService;
import com.dati.mcp.server.pojo.MetricExecution;
import com.dati.mcp.server.pojo.SqlExecution;
import com.dati.mcp.server.pojo.StatementResult;
import com.dati.mcp.server.pojo.ToolTestRequest;
import com.dati.mcp.server.pojo.ToolTestResponse;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AssistantGovernedQueryTest {

    @Test
    void queriesOnlyThroughTheExistingMetricPathAndReturnsRowsWithoutSql() {
        var tools = mock(McpToolTestService.class);
        var query = new AssistantGovernedQuery(tools);
        Map<String, Object> args = Map.of("metric", "m1");
        var select = StatementResult.select(List.of("line", "count"), List.of(List.of("L1", 17)), false);
        var data = new MetricExecution(null, Map.of(), List.of(), new SqlExecution("SELECT private", List.of(select), null));
        long deadline = 123L;
        when(tools.test("service", McpToolType.QUERY_METRIC.name(), new ToolTestRequest(args), deadline))
            .thenReturn(new ToolTestResponse(true, 10, data, null));
        var result = query.query("service", args, deadline).getFirst();
        assertThat(result.columns()).containsExactly("line", "count");
        assertThat(result.rows()).containsExactly(List.of("L1", 17));
    }

    @Test
    void aModelCannotSupplyAnArbitraryServiceOrSql() {
        var tools = mock(McpToolTestService.class);
        var query = new AssistantGovernedQuery(tools);
        assertThatThrownBy(() -> query.query(null, Map.of("metric", "m1"))).isInstanceOf(DatiException.class);
        assertThatThrownBy(() -> query.query("service", Map.of("sql", "SELECT 1"))).isInstanceOf(DatiException.class);
        verifyNoInteractions(tools);
    }
}
