package com.dati.mcp.domain.service;

import com.dati.auth.authentication.User;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.mcp.domain.model.McpServiceSnapshot.MetricDraft;
import com.dati.mcp.domain.model.McpServiceSnapshot.SnapshotContent;
import com.dati.mcp.domain.model.McpToolType;
import org.springframework.stereotype.Component;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Server instructions of a published service, returned by MCP initialize and reused by the playground system
 * prompt: what the service answers, the data sources in scope, the call order of the enabled tools, the date
 * rules, and the caller when one is given.
 */
@Component
public class McpServiceInstructions {

    private record Step(String text, List<McpToolType> tools) {
    }

    private static final List<Step> CALL_ORDER = List.of(
        new Step("Find metrics, tables, and confirmed join keys with %s.",
            List.of(McpToolType.SEARCH_METADATA, McpToolType.SEARCH_SEMANTICS)),
        new Step("Check a metric's parameters, dimensions, and time grains with %s.", List.of(McpToolType.INSPECT_METRIC)),
        new Step("Answer with %s whenever a published metric fits; prefer it over SQL.", List.of(McpToolType.QUERY_METRIC)),
        new Step("Explore tables with %s.",
            List.of(McpToolType.LIST_TABLES, McpToolType.GET_TABLE_INFO, McpToolType.GET_SAMPLE_DATA)),
        new Step("Read view, stored procedure, function, trigger, and event definitions with %s when a report's logic "
            + "lives in the database.", List.of(McpToolType.SEARCH_OBJECTS)),
        new Step("Only when no metric fits, write read-only SELECT statements with %s.",
            List.of(McpToolType.EXECUTE_QUERY_BATCH, McpToolType.EXECUTE_SQL)));

    /** Recorded as the last instruction of a service that publishes report_query_session. */
    private static final String SESSION_REPORT_STEP =
        "After delivering your answer or clarification, call report_query_session once with the user's question, "
            + "your answer summary, outcome, and any missing business terms/codes/metrics you noticed.";

    public String personal(Collection<String> tools) {
        String queryRules = "Use the published query tools for the signed-in caller's authorized subjects.";
        return tools.contains(McpToolType.REPORT_QUERY_SESSION.getToolName())
            ? queryRules + "\n" + SESSION_REPORT_STEP : queryRules;
    }

    private static final ZoneId UTC = ZoneId.of("UTC");

    private final DataSourceService dataSources;

    public McpServiceInstructions(DataSourceService dataSources) {
        this.dataSources = dataSources;
    }

    /**
     * @param toolNames names of the tools the caller sees
     * @param caller    the user the tools run as; null leaves the caller out, as for prompts sent to an external model
     */
    public String build(String serviceName, String serviceDescription, SnapshotContent content,
                        Collection<String> toolNames, User caller) {
        StringBuilder text = new StringBuilder("Read-only data service \"").append(serviceName).append('"');
        String description = serviceDescription == null ? "" : serviceDescription.strip();
        if (!description.isEmpty()) {
            text.append(": ").append(description);
        }
        if (description.isEmpty() || ".。!?！？".indexOf(description.charAt(description.length() - 1)) < 0) {
            text.append('.');
        }

        var briefs = dataSources.getDataSourceBriefs(SnapshotCacheScope.datasources(content));
        if (!briefs.isEmpty()) {
            text.append("\nData sources in scope:");
            briefs.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
                var brief = entry.getValue();
                text.append("\n- ").append(brief.name()).append(" (data_source_id ").append(entry.getKey())
                    .append(", ").append(brief.dbType()).append(')');
                if (brief.description() != null && !brief.description().isBlank()) {
                    text.append(": ").append(brief.description().strip());
                }
            });
        }

        // A listed name is a prebuilt tool only while that tool is enabled, as tools/list then drops a custom tool of the
        // same name; otherwise it names a custom tool. Governance tools are never listed.
        Set<String> prebuilt = content.getPrebuiltTools() == null ? Set.of() : content.getPrebuiltTools().stream()
            .filter(tool -> tool.enabled() && tool.toolType() != null && !tool.toolType().isGovernanceOnly())
            .map(tool -> tool.toolType().getToolName()).filter(Objects::nonNull).collect(Collectors.toSet());
        List<String> steps = new ArrayList<>();
        for (Step step : CALL_ORDER) {
            List<String> names = step.tools().stream().map(McpToolType::getToolName)
                .filter(name -> prebuilt.contains(name) && toolNames.contains(name)).toList();
            if (!names.isEmpty()) {
                steps.add(step.text().formatted(String.join(", ", names)));
            }
        }
        if (!steps.isEmpty()) {
            text.append("\nCall order:");
            for (int i = 0; i < steps.size(); i++) {
                text.append('\n').append(i + 1).append(". ").append(steps.get(i));
            }
        }
        List<String> custom = toolNames.stream().filter(name -> !prebuilt.contains(name)).toList();
        if (!custom.isEmpty()) {
            text.append("\nService-specific tools (").append(String.join(", ", custom))
                .append(") answer the questions their descriptions name; prefer one when it fits.");
        }
        if (prebuilt.contains(McpToolType.REPORT_QUERY_SESSION.getToolName())
            && toolNames.contains(McpToolType.REPORT_QUERY_SESSION.getToolName())) {
            text.append('\n').append(SESSION_REPORT_STEP);
        }

        text.append('\n').append(timeRules(content.getMetrics() == null ? List.of() : content.getMetrics(), Instant.now()));
        if (caller != null) {
            text.append("\nCurrent caller: user name ").append(caller.getName()).append(", user id ").append(caller.getId())
                .append("; use them when a question refers to me or my records.");
        }
        return text.toString();
    }

    /**
     * Date rules for data questions: today in each metric time zone (UTC when none gives one), half-open windows, and
     * trends without empty buckets. Carries the date only, so prompts stay cacheable through the day.
     */
    public static String timeRules(List<MetricDraft> metrics, Instant now) {
        List<ZoneId> zones = metrics.stream().map(McpServiceInstructions::zone).filter(Objects::nonNull)
            .distinct().sorted(Comparator.comparing(ZoneId::getId)).toList();
        if (zones.isEmpty()) {
            zones = List.of(UTC);
        }
        String today = zones.stream().map(zone -> LocalDate.ofInstant(now, zone) + " (" + zone.getId() + ")")
            .collect(Collectors.joining(", "));
        return "Today is " + today + "; resolve relative periods such as this month or last year from this date.\n"
            + "Time windows are half-open [start, end): May 2026 is start 2026-05-01, end 2026-06-01.\n"
            + "Trend results omit empty time buckets: a bucket missing inside the requested window had no matching rows, "
            + "so its count or sum is zero, unless the result was truncated.";
    }

    /**
     * The declared zone; when unset, UTC for a structured metric with a time field, as query_metric reads its windows
     * in UTC, and none for the rest. Null for an invalid zone, which query_metric rejects.
     */
    private static ZoneId zone(MetricDraft metric) {
        String id = metric.timeZone();
        if (id == null || id.isBlank()) {
            boolean utcWindows = StructuredMetricSqlBuilder.isStructured(metric)
                && metric.timeField() != null && !metric.timeField().isBlank();
            return utcWindows ? UTC : null;
        }
        try {
            return ZoneId.of(id.strip());
        } catch (DateTimeException e) {
            return null;
        }
    }
}
