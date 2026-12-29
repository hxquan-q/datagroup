package com.dati.mcp.domain.service;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpServiceSnapshot.MetricDraft;
import com.dati.mcp.domain.model.McpServiceSnapshot.SnapshotContent;
import com.dati.mcp.domain.model.McpServiceSnapshot.TableRelationDraft;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.server.pojo.ToolTestData;
import com.dati.mcp.server.resolver.SnapshotToolResolver;
import com.dati.mcp.server.resolver.SnapshotToolResolver.ResolvedTool;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.OntologyGraph;
import org.springframework.stereotype.Component;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

@Component
public class PublishedToolDispatcher {
    private static final EnumSet<McpToolType> PERSONAL_TOOLS =
        EnumSet.of(McpToolType.SEARCH_SEMANTICS, McpToolType.INSPECT_METRIC,
            McpToolType.QUERY_METRIC, McpToolType.REPORT_QUERY_SESSION);

    private final SnapshotToolResolver resolver;
    private final ToolParameterBinder binder;
    private final Map<McpToolType, ToolExecutor> executors;
    private final PermissionService permissions;

    public PublishedToolDispatcher(SnapshotToolResolver resolver, ToolParameterBinder binder,
                                   List<ToolExecutor> executors, PermissionService permissions) {
        this.resolver = resolver;
        this.binder = binder;
        this.executors = executors.stream().collect(Collectors.toMap(ToolExecutor::getToolType, Function.identity()));
        this.permissions = permissions;
    }

    public Optional<ResolvedTool> resolve(SnapshotContent content, String name) {
        return resolver.resolve(content, name);
    }

    /** The tool definitions available through the protocol for the current caller. */
    public SnapshotContent protocolToolCatalog(SnapshotContent content) {
        if (!RequestContext.isPersonalMcpCall()) {
            return content;
        }
        var catalog = new SnapshotContent();
        if (content.getPrebuiltTools() != null) {
            catalog.setPrebuiltTools(content.getPrebuiltTools().stream()
                .filter(tool -> tool.enabled() && PERSONAL_TOOLS.contains(tool.toolType())).toList());
        }
        return catalog;
    }

    /**
     * The data scopes visible to the current caller. Service-key calls and administrators outside personal MCP
     * see the service's full scope. Personal MCP and regular users see the subject scopes they can query.
     */
    public VisibleScopes visibleScopes(List<McpServiceDataScope> scopeItems) {
        User user = RequestContext.getUser();
        if (RequestContext.isServiceKeyCall()) {
            return new VisibleScopes(true, List.copyOf(scopeItems), subjectIds(scopeItems));
        }
        if (user == null) {
            throw new DatiException(ErrorCode.PERMISSION_DENIED);
        }
        if (!RequestContext.isPersonalMcpCall() && permissions.isAdmin(user)) {
            return new VisibleScopes(true, List.copyOf(scopeItems), subjectIds(scopeItems));
        }
        List<McpServiceDataScope> visible = scopeItems.stream()
            .filter(scope -> scope.getScopeType() == McpDataScopeType.SUBJECT
                && permissions.canSubject(scope.getReferenceId(), Permission.VIEW))
            .toList();
        return new VisibleScopes(false, visible, subjectIds(visible));
    }

    /** The data scopes of a published snapshot visible to the current caller. */
    public VisibleScopes visibleScopes(String serviceId, SnapshotContent content) {
        return visibleScopes(resolver.buildScopeItems(serviceId, content));
    }

    /** Executes a published tool under the current caller's visible scopes. */
    public ToolTestData execute(String serviceId, SnapshotContent content, ResolvedTool tool,
                                Map<String, Object> arguments, Long deadlineNanos) {
        return execute(serviceId, content, tool, arguments, deadlineNanos, visibleScopes(serviceId, content));
    }

    /** Executes a published tool with scopes already resolved for the current caller. */
    public ToolTestData execute(String serviceId, SnapshotContent content, ResolvedTool tool,
                                Map<String, Object> arguments, Long deadlineNanos, VisibleScopes visible) {
        var executor = executors.get(tool.toolType());
        if (executor == null) {
            throw new IllegalStateException("No executor for tool type: " + tool.toolType());
        }
        List<MetricDraft> metrics = visible.metrics(content);
        List<TableRelationDraft> relations = content.getRelations() == null ? List.of()
            : content.getRelations().stream().filter(relation -> visible.includesSubject(relation.subjectId())).toList();
        boolean metricQueryAvailable = !tool.toolType().returnsMetricCallExamples()
            || resolver.resolve(protocolToolCatalog(content), McpToolType.QUERY_METRIC.getToolName())
                .filter(query -> query.toolType() == McpToolType.QUERY_METRIC).isPresent();
        return executor.execute(new ToolExecutionContext(serviceId, tool.toolType(), tool.config(),
            binder.bind(tool.toolType().getParameterType(), arguments), visible.scopes(), metrics, relations, deadlineNanos,
            ToolExecutionContext.usesMetricContext(tool.toolType())
                ? content.getOntology().select(visible::includesSubject, Integer.MAX_VALUE) : OntologyGraph.EMPTY,
            metricQueryAvailable));
    }

    private static List<String> subjectIds(List<McpServiceDataScope> scopeItems) {
        return scopeItems.stream()
            .filter(scope -> scope.getScopeType() == McpDataScopeType.SUBJECT)
            .map(McpServiceDataScope::getReferenceId)
            .distinct()
            .sorted()
            .toList();
    }

    /** Scopes visible to one caller; {@code subjects} is the sorted subject id list of those scopes. */
    public record VisibleScopes(boolean unrestricted, List<McpServiceDataScope> scopes, List<String> subjects) {

        public List<MetricDraft> metrics(SnapshotContent content) {
            return content.getMetrics() == null ? List.of()
                : content.getMetrics().stream().filter(metric -> includesSubject(metric.subjectId())).toList();
        }

        /** Whether a subject's metrics, relations and ontology nodes belong to this caller's view. */
        public boolean includesSubject(String subjectId) {
            return unrestricted || subjects.contains(subjectId);
        }
    }
}
