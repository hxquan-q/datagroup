package com.dati.mcp.domain.service;

import com.dati.auth.authentication.User;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.db.DbType;
import com.dati.mcp.domain.model.McpServiceSnapshot.MetricDraft;
import com.dati.mcp.domain.model.McpServiceSnapshot.SnapshotContent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("McpServiceInstructions tests")
class McpServiceInstructionsTest {

    private final DataSourceService dataSources = mock(DataSourceService.class);
    private final McpServiceInstructions instructions = new McpServiceInstructions(dataSources);

    @Test
    @DisplayName("lists the service, its data sources, and the call order of enabled tools only")
    void describesServiceSourcesAndEnabledToolOrder() {
        var content = new SnapshotContent();
        content.setMetrics(List.of(metric("ds-2", "Asia/Shanghai")));
        when(dataSources.getDataSourceBriefs(Set.of("ds-2"))).thenReturn(Map.of("ds-2",
            new DataSourceService.DsBrief("ERP", DbType.MYSQL, "erp", " Orders and refunds ")));

        String text = instructions.build("Sales", "Sales questions", content,
            List.of("execute_sql", "query_metric", "search_semantics", "get_table_schema", "list_open_orders"), null);

        assertThat(text).startsWith(String.join("\n",
            "Read-only data service \"Sales\": Sales questions.",
            "Data sources in scope:",
            "- ERP (data_source_id ds-2, MYSQL): Orders and refunds",
            "Call order:",
            "1. Find metrics, tables, and confirmed join keys with search_semantics.",
            "2. Answer with query_metric whenever a published metric fits; prefer it over SQL.",
            "3. Explore tables with get_table_schema.",
            "4. Only when no metric fits, write read-only SELECT statements with execute_sql.",
            "Service-specific tools (list_open_orders) answer the questions their descriptions name; prefer one when it fits.",
            "Today is "));
        assertThat(text).contains("(Asia/Shanghai)", "half-open").doesNotContain("Current caller");
    }

    @Test
    @DisplayName("keeps the closing punctuation of the service description")
    void keepsDescriptionPunctuation() {
        String text = instructions.build("Sales", " 销售问数（只读）。 ", new SnapshotContent(), List.of(), null);

        assertThat(text).startsWith("Read-only data service \"Sales\": 销售问数（只读）。\nToday is ");
    }

    @Test
    @DisplayName("names the caller when one is given")
    void namesTheCaller() {
        var caller = new User();
        caller.setId("u-1");
        caller.setName("alice");

        String text = instructions.build("Sales", " ", new SnapshotContent(), List.of(), caller);

        assertThat(text).startsWith("Read-only data service \"Sales\".\nToday is ")
            .endsWith("\nCurrent caller: user name alice, user id u-1; use them when a question refers to me or my records.");
    }

    @Test
    @DisplayName("time rules give today in each valid metric zone and skip blank or unknown zones")
    void todayInEachMetricZone() {
        var metrics = List.of(metric("ds", "UTC"), metric("ds", "Asia/Shanghai"), metric("ds", "Beijing"),
            metric("ds", " "), metric("ds", null), metric("ds", " Asia/Shanghai "));

        assertThat(McpServiceInstructions.timeRules(metrics, Instant.parse("2026-05-31T20:00:00Z"))).isEqualTo(
            "Today is 2026-06-01 (Asia/Shanghai), 2026-05-31 (UTC); resolve relative periods such as this month or last year from this date.\n"
                + "Time windows are half-open [start, end): May 2026 is start 2026-05-01, end 2026-06-01.\n"
                + "Trend results omit empty time buckets; a missing bucket means no matching rows, so its count or sum is zero.");
    }

    @Test
    @DisplayName("time rules fall back to UTC, the zone query_metric reads windows in, when no metric declares a valid zone")
    void todayInUtcWithoutMetricZones() {
        assertThat(McpServiceInstructions.timeRules(List.of(metric("ds", "Beijing")), Instant.parse("2026-05-31T20:00:00Z")))
            .startsWith("Today is 2026-05-31 (UTC); ");
    }

    private static MetricDraft metric(String dataSourceId, String timeZone) {
        return new MetricDraft("m", "s", dataSourceId, "code", "name", null, List.of(), null, null, null, timeZone,
            List.of(), null, List.of(), null, null, 1);
    }
}
