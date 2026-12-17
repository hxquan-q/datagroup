package com.dati.mcp.domain.service;

import com.dati.auth.authentication.User;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.db.DbType;
import com.dati.mcp.domain.model.McpServiceSnapshot.MetricDraft;
import com.dati.mcp.domain.model.McpServiceSnapshot.PrebuiltToolDraft;
import com.dati.mcp.domain.model.McpServiceSnapshot.SnapshotContent;
import com.dati.mcp.domain.model.McpToolType;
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
        content.setPrebuiltTools(List.of(prebuilt(McpToolType.EXECUTE_SQL, true), prebuilt(McpToolType.QUERY_METRIC, true),
            prebuilt(McpToolType.SEARCH_SEMANTICS, true), prebuilt(McpToolType.GET_TABLE_INFO, true),
            prebuilt(McpToolType.INSPECT_METRIC, false), prebuilt(McpToolType.UPSERT_TERM, false)));
        when(dataSources.getDataSourceBriefs(Set.of("ds-2"))).thenReturn(Map.of("ds-2",
            new DataSourceService.DsBrief("ERP", DbType.MYSQL, "erp", " Orders and refunds ")));

        // Governance tools are never listed, so a tool under one of their names is a custom tool
        String text = instructions.build("Sales", "Sales questions", content, List.of("execute_sql", "query_metric",
            "search_semantics", "get_table_schema", "list_open_orders", "upsert_business_term"), null);

        assertThat(text).startsWith(String.join("\n",
            "Read-only data service \"Sales\": Sales questions.",
            "Data sources in scope:",
            "- ERP (data_source_id ds-2, MYSQL): Orders and refunds",
            "Call order:",
            "1. Find metrics, tables, and confirmed join keys with search_semantics.",
            "2. Answer with query_metric whenever a published metric fits; prefer it over SQL.",
            "3. Explore tables with get_table_schema.",
            "4. Only when no metric fits, write read-only SELECT statements with execute_sql.",
            "Service-specific tools (list_open_orders, upsert_business_term) answer the questions their descriptions name; prefer one when it fits.",
            "Today is "));
        assertThat(text).contains("(Asia/Shanghai)", "half-open").doesNotContain("Current caller");
    }

    @Test
    @DisplayName("a custom tool under the name of a disabled prebuilt tool is service-specific, not a call order step")
    void customToolUnderDisabledPrebuiltName() {
        var content = new SnapshotContent();
        content.setPrebuiltTools(List.of(prebuilt(McpToolType.QUERY_METRIC, true), prebuilt(McpToolType.EXECUTE_SQL, false)));

        String text = instructions.build("Sales", null, content, List.of("query_metric", "execute_sql"), null);

        assertThat(text).startsWith(String.join("\n",
            "Read-only data service \"Sales\".",
            "Call order:",
            "1. Answer with query_metric whenever a published metric fits; prefer it over SQL.",
            "Service-specific tools (execute_sql) answer the questions their descriptions name; prefer one when it fits.",
            "Today is "));
    }

    @Test
    @DisplayName("points to search_objects for database object definitions before free SQL")
    void objectSearchStep() {
        var content = new SnapshotContent();
        content.setPrebuiltTools(List.of(prebuilt(McpToolType.SEARCH_OBJECTS, true), prebuilt(McpToolType.EXECUTE_SQL, true)));

        String text = instructions.build("Sales", null, content, List.of("search_objects", "execute_sql"), null);

        assertThat(text).startsWith(String.join("\n",
            "Read-only data service \"Sales\".",
            "Call order:",
            "1. Read view, stored procedure, function, trigger, and event definitions with search_objects when a report's logic lives in the database.",
            "2. Only when no metric fits, write read-only SELECT statements with execute_sql.",
            "Today is "));
    }

    @Test
    @DisplayName("report_query_session adds a closing step asking for the turn to be recorded")
    void sessionReportStep() {
        var content = new SnapshotContent();
        content.setPrebuiltTools(List.of(prebuilt(McpToolType.REPORT_QUERY_SESSION, true),
            prebuilt(McpToolType.EXECUTE_SQL, true)));

        String text = instructions.build("Sales", null, content,
            List.of("report_query_session", "execute_sql"), null);

        assertThat(text).startsWith(String.join("\n",
            "Read-only data service \"Sales\".",
            "Call order:",
            "1. Only when no metric fits, write read-only SELECT statements with execute_sql.",
            "After delivering your answer or clarification, call report_query_session once with the user's question, "
                + "your answer summary, outcome, and any missing business terms/codes/metrics you noticed.",
            "Today is "));
    }

    @Test
    @DisplayName("a disabled report_query_session adds no closing step")
    void disabledSessionReportAddsNoStep() {
        var content = new SnapshotContent();
        content.setPrebuiltTools(List.of(prebuilt(McpToolType.REPORT_QUERY_SESSION, false)));

        String text = instructions.build("Sales", null, content, List.of(), null);

        assertThat(text).doesNotContain("report_query_session");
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
    @DisplayName("time rules give today in each metric zone, UTC for a structured metric without one, and skip unknown zones")
    void todayInEachMetricZone() {
        var metrics = List.of(metric("ds", "Asia/Shanghai"), metric("ds", "Beijing"),
            metric("ds", " "), metric("ds", null), metric("ds", " Asia/Shanghai "));

        assertThat(McpServiceInstructions.timeRules(metrics, Instant.parse("2026-05-31T20:00:00Z"))).isEqualTo(
            "Today is 2026-06-01 (Asia/Shanghai), 2026-05-31 (UTC); resolve relative periods such as this month or last year from this date.\n"
                + "Time windows are half-open [start, end): May 2026 is start 2026-05-01, end 2026-06-01.\n"
                + "Trend results omit empty time buckets: a bucket missing inside the requested window had no matching rows, "
                + "so its count or sum is zero, unless the result was truncated.");
    }

    @Test
    @DisplayName("time rules take declared zones from every metric, and UTC for an unset zone only where query_metric reads windows in it")
    void unsetZoneMeansUtcOnlyForStructuredWindows() {
        var metrics = List.of(metric("ds", "Asia/Shanghai"), templateMetric("Asia/Tokyo"), templateMetric(null),
            metric("ds", null, null));

        assertThat(McpServiceInstructions.timeRules(metrics, Instant.parse("2026-05-31T20:00:00Z")))
            .startsWith("Today is 2026-06-01 (Asia/Shanghai), 2026-06-01 (Asia/Tokyo); ");
    }

    @Test
    @DisplayName("time rules fall back to UTC when no metric gives a valid zone")
    void todayInUtcWithoutMetricZones() {
        assertThat(McpServiceInstructions.timeRules(List.of(metric("ds", "Beijing"), templateMetric(null)),
            Instant.parse("2026-05-31T20:00:00Z"))).startsWith("Today is 2026-05-31 (UTC); ");
    }

    private static PrebuiltToolDraft prebuilt(McpToolType type, boolean enabled) {
        return new PrebuiltToolDraft("s", type, enabled, null);
    }

    /** A structured metric whose time windows query_metric reads in the given zone, UTC when unset. */
    private static MetricDraft metric(String dataSourceId, String timeZone) {
        return metric(dataSourceId, "created_at", timeZone);
    }

    private static MetricDraft metric(String dataSourceId, String timeField, String timeZone) {
        return new MetricDraft("m", "s", dataSourceId, "code", "name", null, List.of(), null, "day", timeField, timeZone,
            List.of(), List.of(), "SUM(amount)", null, "orders", null, List.of(), null, null, 1);
    }

    /** A metric run from its SQL template, whose windows query_metric passes through without a zone. */
    private static MetricDraft templateMetric(String timeZone) {
        return new MetricDraft("t", "s", "ds", "template_code", "template", null, List.of(), null, null, "created_at",
            timeZone, List.of(), "SELECT COUNT(*) FROM orders", List.of(), null, null, 1);
    }
}
