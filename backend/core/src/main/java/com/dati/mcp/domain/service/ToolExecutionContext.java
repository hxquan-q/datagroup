package com.dati.mcp.domain.service;

import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.ToolConfig;
import com.dati.semantic.domain.model.OntologyGraph;

import java.util.List;
import java.util.Map;

public record ToolExecutionContext(String serviceId, McpToolType toolType,
                                   ToolConfig config, Object arguments,
                                   List<McpServiceDataScope> scopeItems,
                                   List<McpServiceSnapshot.MetricDraft> metrics,
                                   List<McpServiceSnapshot.TableRelationDraft> relations,
                                   Long deadlineNanos, OntologyGraph ontology, boolean metricQueryAvailable) {

    static boolean usesMetricContext(McpToolType type) {
        return type == McpToolType.SEARCH_METADATA || type == McpToolType.SEARCH_SEMANTICS
            || type == McpToolType.INSPECT_METRIC || type == McpToolType.QUERY_METRIC;
    }

    public ToolExecutionContext(String serviceId, McpToolType toolType, ToolConfig config, Object arguments,
                                List<McpServiceDataScope> scopeItems, List<McpServiceSnapshot.MetricDraft> metrics,
                                List<McpServiceSnapshot.TableRelationDraft> relations,
                                Long deadlineNanos, OntologyGraph ontology) {
        this(serviceId, toolType, config, arguments, scopeItems, metrics, relations, deadlineNanos, ontology, true);
    }

    public ToolExecutionContext(String serviceId, McpToolType toolType, ToolConfig config, Object arguments,
                                List<McpServiceDataScope> scopeItems, List<McpServiceSnapshot.MetricDraft> metrics,
                                List<McpServiceSnapshot.TableRelationDraft> relations, Long deadlineNanos) {
        this(serviceId, toolType, config, arguments, scopeItems, metrics, relations, deadlineNanos, OntologyGraph.EMPTY);
    }

    public ToolExecutionContext(String serviceId, McpToolType toolType,
                                ToolConfig config, Object arguments,
                                List<McpServiceDataScope> scopeItems,
                                List<McpServiceSnapshot.MetricDraft> metrics,
                                List<McpServiceSnapshot.TableRelationDraft> relations) {
        this(serviceId, toolType, config, arguments, scopeItems, metrics, relations, null);
    }

    public ToolExecutionContext(String serviceId, McpToolType toolType,
                                ToolConfig config, Object arguments,
                                List<McpServiceDataScope> scopeItems) {
        this(serviceId, toolType, config, arguments, scopeItems, List.of(), List.of());
    }

    public ToolExecutionContext(String serviceId, McpToolType toolType,
                                ToolConfig config, Object arguments,
                                List<McpServiceDataScope> scopeItems,
                                List<McpServiceSnapshot.MetricDraft> metrics) {
        this(serviceId, toolType, config, arguments, scopeItems, metrics, List.of());
    }

    /** Returns the bound parameter record; dynamic tools (PARAMETERIZED_SQL) have none. */
    @SuppressWarnings("unchecked")
    public <T> T args(Class<T> type) {
        if (!type.isInstance(arguments)) {
            throw new IllegalStateException("Tool " + toolType + " expects " + type.getSimpleName()
                + " but got " + (arguments == null ? "null" : arguments.getClass().getSimpleName()));
        }
        return (T) arguments;
    }

    /** Returns the raw argument map; only dynamic tools (PARAMETERIZED_SQL) use this. */
    @SuppressWarnings("unchecked")
    public Map<String, Object> argumentsMap() {
        if (!(arguments instanceof Map<?, ?>)) {
            throw new IllegalStateException("Tool " + toolType + " arguments are not a Map");
        }
        return (Map<String, Object>) arguments;
    }
}
