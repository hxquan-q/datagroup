package com.dati.mcp.domain.service;

import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpServiceSnapshot.MetricDraft;
import com.dati.mcp.domain.model.McpServiceSnapshot.SnapshotContent;
import com.dati.mcp.domain.model.McpServiceSnapshot.TableRelationDraft;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.server.pojo.ToolTestData;
import com.dati.mcp.server.resolver.SnapshotToolResolver;
import com.dati.mcp.server.resolver.SnapshotToolResolver.ResolvedTool;
import com.dati.semantic.domain.model.OntologyGraph;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

@Component
public class PublishedToolDispatcher {
    private final SnapshotToolResolver resolver;
    private final ToolParameterBinder binder;
    private final Map<McpToolType, ToolExecutor> executors;

    public PublishedToolDispatcher(SnapshotToolResolver resolver, ToolParameterBinder binder, List<ToolExecutor> executors) {
        this.resolver = resolver;
        this.binder = binder;
        this.executors = executors.stream().collect(Collectors.toMap(ToolExecutor::getToolType, Function.identity()));
    }

    public Optional<ResolvedTool> resolve(SnapshotContent content, String name) {
        return resolver.resolve(content, name);
    }

    public ToolTestData execute(String serviceId, SnapshotContent content, ResolvedTool tool,
                                Map<String, Object> arguments, Long deadlineNanos, Predicate<String> includeSubject) {
        var executor = executors.get(tool.toolType());
        if (executor == null) {
            throw new IllegalStateException("No executor for tool type: " + tool.toolType());
        }
        var scopes = resolver.buildScopeItems(serviceId, content).stream()
            .filter(scope -> scope.getScopeType() != McpDataScopeType.SUBJECT || includeSubject.test(scope.getReferenceId()))
            .toList();
        List<MetricDraft> metrics = content.getMetrics() == null ? List.of()
            : content.getMetrics().stream().filter(metric -> includeSubject.test(metric.subjectId())).toList();
        List<TableRelationDraft> relations = content.getRelations() == null ? List.of()
            : content.getRelations().stream().filter(relation -> includeSubject.test(relation.subjectId())).toList();
        boolean metricQueryAvailable = switch (tool.toolType()) {
            case INSPECT_METRIC, SEARCH_SEMANTICS, SEARCH_METADATA -> resolver.resolve(content, McpToolType.QUERY_METRIC.getToolName())
                .filter(query -> query.toolType() == McpToolType.QUERY_METRIC).isPresent();
            default -> true;
        };
        return executor.execute(new ToolExecutionContext(serviceId, tool.toolType(), tool.config(),
            binder.bind(tool.toolType().getParameterType(), arguments), scopes, metrics, relations, deadlineNanos,
            tool.toolType() == McpToolType.INSPECT_METRIC || tool.toolType() == McpToolType.SEARCH_SEMANTICS
                ? content.getOntology().select(includeSubject, Integer.MAX_VALUE) : OntologyGraph.EMPTY,
            metricQueryAvailable));
    }
}
