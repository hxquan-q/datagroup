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
import java.util.Arrays;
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
        new Step("Only when no metric fits, write read-only SELECT statements with %s.",
            List.of(McpToolType.EXECUTE_QUERY_BATCH, McpToolType.EXECUTE_SQL)));

    private static final Set<String> PREBUILT_NAMES = Arrays.stream(McpToolType.values())
        .map(McpToolType::getToolName).filter(Objects::nonNull).collect(Collectors.toUnmodifiableSet());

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

        List<String> steps = new ArrayList<>();
        for (Step step : CALL_ORDER) {
            List<String> names = step.tools().stream().map(McpToolType::getToolName).filter(toolNames::contains).toList();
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
        List<String> custom = toolNames.stream().filter(name -> !PREBUILT_NAMES.contains(name)).toList();
        if (!custom.isEmpty()) {
            text.append("\nService-specific tools (").append(String.join(", ", custom))
                .append(") answer the questions their descriptions name; prefer one when it fits.");
        }

        text.append('\n').append(timeRules(content.getMetrics() == null ? List.of() : content.getMetrics(), Instant.now()));
        if (caller != null) {
            text.append("\nCurrent caller: user name ").append(caller.getName()).append(", user id ").append(caller.getId())
                .append("; use them when a question refers to me or my records.");
        }
        return text.toString();
    }

    /**
     * Date rules for data questions: today in the metric time zones (UTC when no metric declares a valid one, the zone
     * query_metric reads windows in), half-open windows, and trends without empty buckets. Carries the date only, so
     * prompts stay cacheable through the day.
     */
    public static String timeRules(List<MetricDraft> metrics, Instant now) {
        List<ZoneId> zones = metrics.stream().map(metric -> zone(metric.timeZone())).filter(Objects::nonNull)
            .distinct().sorted(Comparator.comparing(ZoneId::getId)).toList();
        if (zones.isEmpty()) {
            zones = List.of(ZoneId.of("UTC"));
        }
        String today = zones.stream().map(zone -> LocalDate.ofInstant(now, zone) + " (" + zone.getId() + ")")
            .collect(Collectors.joining(", "));
        return "Today is " + today + "; resolve relative periods such as this month or last year from this date.\n"
            + "Time windows are half-open [start, end): May 2026 is start 2026-05-01, end 2026-06-01.\n"
            + "Trend results omit empty time buckets; a missing bucket means no matching rows, so its count or sum is zero.";
    }

    private static ZoneId zone(String id) {
        if (id == null || id.isBlank()) {
            return null;
        }
        try {
            return ZoneId.of(id.strip());
        } catch (DateTimeException e) {
            return null;
        }
    }
}
