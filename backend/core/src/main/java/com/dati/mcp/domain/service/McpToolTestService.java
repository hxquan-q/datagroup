package com.dati.mcp.domain.service;

import com.dati.mcp.audit.McpAuditTrail;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.repository.dao.McpServiceDataScopeDAO;
import com.dati.mcp.repository.mapper.McpServiceDataScopeMapper;
import com.dati.mcp.repository.mapper.McpServiceSnapshotMapper;
import com.dati.mcp.server.pojo.ToolTestData;
import com.dati.mcp.server.pojo.ToolTestError;
import com.dati.mcp.server.pojo.ToolTestRequest;
import com.dati.mcp.server.pojo.ToolTestResponse;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.service.MetricService;
import com.dati.semantic.domain.model.OntologyGraph;
import com.dati.semantic.domain.service.OntologyGraphService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
public class McpToolTestService {

    private final ToolResolver toolResolver;
    private final McpServiceDataScopeDAO scopeDAO;
    private final ToolParameterBinder parameterBinder;
    private final Map<McpToolType, ToolExecutor> executorMap;
    private final PermissionService permissionService;
    private final McpScopeResolver scopeResolver;
    private final MetricService metricService;
    private final OntologyGraphService ontology;
    private final McpTableRelationSnapshotService relationSnapshotService;
    private final McpAuditTrail audit;

    public McpToolTestService(ToolResolver toolResolver, McpServiceDataScopeDAO scopeDAO,
                              List<ToolExecutor> toolExecutorList,
                              ToolParameterBinder parameterBinder,
                              PermissionService permissionService,
                              McpScopeResolver scopeResolver,
                              MetricService metricService,
                              McpTableRelationSnapshotService relationSnapshotService, OntologyGraphService ontology,
                              McpAuditTrail audit) {
        this.toolResolver = toolResolver;
        this.scopeDAO = scopeDAO;
        this.parameterBinder = parameterBinder;
        this.executorMap = toolExecutorList.stream().collect(Collectors.toMap(ToolExecutor::getToolType, Function.identity()));
        this.permissionService = permissionService;
        this.scopeResolver = scopeResolver;
        this.metricService = metricService;
        this.ontology = ontology;
        this.relationSnapshotService = relationSnapshotService;
        this.audit = audit;
    }

    public ToolTestResponse test(String serviceId, String toolId, ToolTestRequest request) {
        return test(serviceId, toolId, request, null);
    }

    public ToolTestResponse test(String serviceId, String toolId, ToolTestRequest request, Long deadlineNanos) {
        permissionService.requireMcpService(serviceId, Permission.EDIT);
        long start = System.currentTimeMillis();
        try {
            ToolTestData data = audit.record(serviceId, null, "TOOL_TEST", toolId, request.arguments(),
                () -> executeTestTool(serviceId, toolId, request, deadlineNanos));
            return new ToolTestResponse(true, System.currentTimeMillis() - start, data, null);
        } catch (ToolExecuteException e) {
            return new ToolTestResponse(false, System.currentTimeMillis() - start, null,
                new ToolTestError(e.getErrorCategory(), e.getMessage()));
        }
    }

    private ToolTestData executeTestTool(String serviceId, String toolId, ToolTestRequest request, Long deadlineNanos) {
        ToolResolver.ResolvedTool tool = toolResolver.resolve(serviceId, toolId);
        List<McpServiceDataScope> scopeItems = scopeResolver.resolve(scopeDAO.findAllByServiceId(serviceId)
            .stream().map(McpServiceDataScopeMapper::toModel).toList());
        List<String> subjectIds = scopeItems.stream()
            .filter(scope -> scope.getScopeType() == com.dati.mcp.domain.model.McpDataScopeType.SUBJECT)
            .map(McpServiceDataScope::getReferenceId)
            .distinct()
            .toList();
        List<String> readableSubjectIds = subjectIds.stream()
            .filter(subjectId -> permissionService.canSubject(subjectId, Permission.VIEW))
            .toList();
        List<com.dati.mcp.domain.model.McpServiceSnapshot.MetricDraft> metrics = List.of();
        if (tool.toolType() == McpToolType.SEARCH_SEMANTICS || tool.toolType() == McpToolType.QUERY_METRIC
                || tool.toolType() == McpToolType.INSPECT_METRIC || tool.toolType() == McpToolType.SEARCH_METADATA) {
            metrics = metricService.getMetricsBySubjectIds(readableSubjectIds).stream()
                .map(McpServiceSnapshotMapper::toMetricDraft)
                .toList();
        }
        List<com.dati.mcp.domain.model.McpServiceSnapshot.TableRelationDraft> relations = List.of();
        if (tool.toolType() == McpToolType.SEARCH_METADATA || tool.toolType() == McpToolType.LIST_TABLES
                || tool.toolType() == McpToolType.GET_TABLE_INFO || tool.toolType() == McpToolType.SEARCH_SEMANTICS
                || tool.toolType() == McpToolType.QUERY_METRIC || tool.toolType() == McpToolType.INSPECT_METRIC) {
            relations = relationSnapshotService.buildRelationDrafts(readableSubjectIds, scopeItems);
        }
        ToolExecutionContext ctx = new ToolExecutionContext(
            serviceId, tool.toolType(), tool.config(),
            parameterBinder.bind(tool.toolType().getParameterType(), request.arguments()),
            scopeItems,
            metrics,
            relations,
            deadlineNanos,
            tool.toolType() == McpToolType.SEARCH_SEMANTICS || tool.toolType() == McpToolType.INSPECT_METRIC
                ? ontology.buildSnapshot(readableSubjectIds) : OntologyGraph.EMPTY,
            !tool.toolType().returnsMetricCallExamples() || toolResolver.isPrebuiltEnabled(serviceId, McpToolType.QUERY_METRIC));
        ToolExecutor executor = executorMap.get(tool.toolType());
        if (executor == null) {
            throw new IllegalStateException(
                "No ToolExecutor registered for " + tool.toolType());
        }
        return executor.execute(ctx);
    }

}
