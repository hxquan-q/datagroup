package com.dati.mcp.server.endpoint;

import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.mcp.audit.McpAuditTrail;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.ToolConfig.ParamSqlConfig;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.domain.service.McpServiceInstructions;
import com.dati.mcp.domain.service.PublishedMetricResolver;
import com.dati.mcp.domain.service.PublishedToolDispatcher;
import com.dati.mcp.domain.service.PublishedToolDispatcher.VisibleScopes;
import com.dati.mcp.domain.service.SnapshotCacheScope;
import com.dati.mcp.domain.service.SystemVariableResolver;
import com.dati.mcp.domain.service.ToolExecuteException;
import com.dati.mcp.domain.service.ToolResultCache;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.mcp.server.converter.ToolDefinitionConverter;
import com.dati.mcp.server.converter.PromptDefinitionConverter;
import com.dati.mcp.server.converter.ToolResultConverter;
import com.dati.mcp.server.pojo.BatchExecution;
import com.dati.mcp.server.pojo.SqlExecution;
import com.dati.mcp.server.pojo.ToolTestData;
import com.dati.permission.repository.dao.UserDataGrantDAO;
import com.dati.permission.repository.po.UserDataGrantPO;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.DateTimeException;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * JSON-RPC method dispatch for the MCP endpoint. Stateless: every request is
 * processed independently against the active snapshot content.
 */
@Slf4j
@Component
public class McpProtocolHandler {

    static final String PROTOCOL_VERSION = "2025-11-25";

    private final ToolDefinitionConverter toolDefinitionConverter;
    private final PublishedToolDispatcher dispatcher;
    private final ToolResultConverter toolResultConverter;
    private final PromptDefinitionConverter promptDefinitionConverter;
    private final ToolResultCache resultCache;
    private final UserDataGrantDAO dataGrants;
    private final McpAuditTrail audit;
    private final McpServiceInstructions instructions;
    private final McpJsonMapper jsonMapper = McpJsonDefaults.getMapper();

    public McpProtocolHandler(ToolDefinitionConverter toolDefinitionConverter,
                              PublishedToolDispatcher dispatcher,
                              ToolResultConverter toolResultConverter,
                              PromptDefinitionConverter promptDefinitionConverter,
                              ToolResultCache resultCache, UserDataGrantDAO dataGrants,
                              McpAuditTrail audit, McpServiceInstructions instructions) {
        this.toolDefinitionConverter = toolDefinitionConverter;
        this.instructions = instructions;
        this.dispatcher = dispatcher;
        this.toolResultConverter = toolResultConverter;
        this.promptDefinitionConverter = promptDefinitionConverter;
        this.resultCache = resultCache;
        this.dataGrants = dataGrants;
        this.audit = audit;
    }

    public McpSchema.JSONRPCResponse handle(McpServicePO service,
                                            McpServiceSnapshot.SnapshotContent content,
                                            McpSchema.JSONRPCRequest request) {
        return handle(service, content, request, () -> dispatcher.visibleScopes(service.getId(), content));
    }

    McpSchema.JSONRPCResponse handle(McpServicePO service, McpServiceSnapshot.SnapshotContent content,
                                     McpSchema.JSONRPCRequest request, Supplier<VisibleScopes> scopes) {
        if (RequestContext.isPersonalMcpCall() && (McpSchema.METHOD_PROMPT_LIST.equals(request.method())
            || McpSchema.METHOD_PROMPT_GET.equals(request.method()))) {
            return McpSchema.JSONRPCResponse.error(request.id(), methodNotImplemented(request.method()));
        }
        try {
            return switch (request.method()) {
                case McpSchema.METHOD_INITIALIZE -> handleInitialize(service, content, request);
                case McpSchema.METHOD_PING -> McpSchema.JSONRPCResponse.result(request.id(), Map.of());
                case McpSchema.METHOD_TOOLS_LIST -> handleToolsList(service, content, request);
                case McpSchema.METHOD_TOOLS_CALL -> handleToolsCall(service.getId(), service.getActiveVersionNumber(),
                    content, request, service.getCallTimeoutSeconds(), scopes);
                case McpSchema.METHOD_PROMPT_LIST -> handlePromptsList(content, request);
                case McpSchema.METHOD_PROMPT_GET -> handlePromptsGet(content, request);
                default -> McpSchema.JSONRPCResponse.error(request.id(), methodNotImplemented(request.method()));
            };
        } catch (ToolExecuteException e) {
            return toolError(request, service, content, e);
        } catch (DatiException e) {
            if (e.getCode() == ErrorCode.PERMISSION_DENIED) {
                if (McpSchema.METHOD_TOOLS_CALL.equals(request.method())) {
                    return toolError(request, service, content, new ToolExecuteException(ToolError.PERMISSION_DENIED));
                }
                return McpSchema.JSONRPCResponse.error(request.id(),
                    new McpSchema.JSONRPCResponse.JSONRPCError(McpSchema.ErrorCodes.INVALID_REQUEST,
                        ErrorCode.PERMISSION_DENIED.getTemplate(),
                        Map.of("datagroup/errorCode", ErrorCode.PERMISSION_DENIED.name())));
            }
            return internalError(request, e);
        } catch (Exception e) {
            return internalError(request, e);
        }
    }

    private McpSchema.JSONRPCResponse toolError(McpSchema.JSONRPCRequest request, McpServicePO service,
                                                McpServiceSnapshot.SnapshotContent content, ToolExecuteException e) {
        Map<String, Object> meta = McpSchema.METHOD_TOOLS_CALL.equals(request.method())
            ? publishedMeta(service.getActiveVersionNumber(), content) : Map.of();
        return McpSchema.JSONRPCResponse.result(request.id(), toolResultConverter.toError(e, meta));
    }

    private McpSchema.JSONRPCResponse internalError(McpSchema.JSONRPCRequest request, Exception e) {
        log.error("MCP request failed: {}", e.getMessage(), e);
        return McpSchema.JSONRPCResponse.error(request.id(),
            new McpSchema.JSONRPCResponse.JSONRPCError(McpSchema.ErrorCodes.INTERNAL_ERROR, "Internal error: " + e.getMessage(), null));
    }

    public boolean hasEnabledPrompts(McpServiceSnapshot.SnapshotContent content) {
        return content.getPrompts() != null
            && content.getPrompts().stream().anyMatch(McpServiceSnapshot.PromptDraft::enabled);
    }

    private McpSchema.JSONRPCResponse handleInitialize(McpServicePO service,
                                                       McpServiceSnapshot.SnapshotContent content,
                                                       McpSchema.JSONRPCRequest request) {
        var capabilities = McpSchema.ServerCapabilities.builder();
        boolean personal = RequestContext.isPersonalMcpCall();
        List<McpSchema.Tool> tools = toolDefinitionConverter.convert(dispatcher.protocolToolCatalog(content));
        if (!tools.isEmpty()) {
            capabilities.tools(false);
        }
        if (!personal && hasEnabledPrompts(content)) {
            capabilities.prompts(false);
        }
        // Name and description as published with the active version: the service row may hold unpublished draft edits
        var info = content.getServiceInfo();
        var serverInfoBuilder = McpSchema.Implementation.builder(info.getName(),
            "v" + (service.getActiveVersionNumber() == null ? 0 : service.getActiveVersionNumber()));
        if (!personal && info.getDescription() != null && !info.getDescription().isBlank()) {
            serverInfoBuilder.description(info.getDescription());
        }
        var serverInfo = serverInfoBuilder.build();
        var result = McpSchema.InitializeResult.builder(
                PROTOCOL_VERSION, capabilities.build(), serverInfo)
            .meta(publishedMeta(service.getActiveVersionNumber(), content));
        List<String> toolNames = tools.stream().map(McpSchema.Tool::name).toList();
        result.instructions(personal ? instructions.personal(toolNames)
            : instructions.build(info.getName(), info.getDescription(), content, toolNames, RequestContext.getUser()));
        return McpSchema.JSONRPCResponse.result(request.id(), result.build());
    }

    private Map<String, Object> publishedMeta(Integer version, McpServiceSnapshot.SnapshotContent content) {
        var info = content.getServiceInfo();
        String code = info == null ? null : info.getCode();
        if (code == null || code.isBlank() || version == null || version < 1) {
            return Map.of();
        }
        return Map.of("datagroup/publishedService", Map.of("code", code, "version", version));
    }

    private McpSchema.JSONRPCResponse handleToolsList(McpServicePO service, McpServiceSnapshot.SnapshotContent content,
                                                      McpSchema.JSONRPCRequest request) {
        return McpSchema.JSONRPCResponse.result(request.id(),
            McpSchema.ListToolsResult.builder(toolDefinitionConverter.convert(dispatcher.protocolToolCatalog(content)))
                .meta(publishedMeta(service.getActiveVersionNumber(), content)).build());
    }

    private McpSchema.JSONRPCResponse handleToolsCall(String serviceId,
                                                      Integer versionNumber,
                                                      McpServiceSnapshot.SnapshotContent content,
                                                      McpSchema.JSONRPCRequest request, Integer callTimeoutSeconds,
                                                      Supplier<VisibleScopes> scopes) {
        var subjects = SnapshotCacheScope.subjects(content);
        try (var call = audit.begin(serviceId, versionNumber, "MCP_HTTP",
                subjects.size() == 1 ? subjects.iterator().next() : null, null)) {
            try {
                return executeToolCall(serviceId, versionNumber, content, request, callTimeoutSeconds, call, scopes);
            } catch (RuntimeException e) {
                call.failure(e);
                throw e;
            }
        }
    }

    private McpSchema.JSONRPCResponse executeToolCall(String serviceId, Integer versionNumber,
            McpServiceSnapshot.SnapshotContent content, McpSchema.JSONRPCRequest request, Integer callTimeoutSeconds,
            McpAuditTrail.Call call, Supplier<VisibleScopes> scopes) {
        McpSchema.CallToolRequest callReq = parseParams(request, McpSchema.CallToolRequest.class);
        String name = callReq == null ? null : callReq.name();
        call.tool(name);
        if (name == null || name.isBlank()) {
            String message = "Missing required parameter: name";
            call.failure("PARAM_MISSING", message);
            return McpSchema.JSONRPCResponse.error(request.id(),
                new McpSchema.JSONRPCResponse.JSONRPCError(McpSchema.ErrorCodes.INVALID_PARAMS, message, null));
        }
        call.arguments(callReq.arguments());
        var tool = dispatcher.resolve(dispatcher.protocolToolCatalog(content), name)
            .filter(resolved -> !resolved.toolType().isGovernanceOnly()).orElse(null);
        if (tool == null) {
            String message = "Unknown tool: " + name;
            call.failure("TOOL_NOT_FOUND", message);
            return McpSchema.JSONRPCResponse.error(request.id(),
                new McpSchema.JSONRPCResponse.JSONRPCError(McpSchema.ErrorCodes.INVALID_PARAMS, message, null));
        }
        Map<String, Object> arguments = callReq.arguments() == null ? Map.of() : callReq.arguments();
        var visible = scopes.get();
        var user = RequestContext.getUser();
        String source = null;
        if ((tool.toolType() == McpToolType.EXECUTE_SQL || tool.toolType() == McpToolType.EXECUTE_QUERY_BATCH)
            && arguments.get("data_source_id") instanceof String requestedSource) {
            source = requestedSource;
        }
        ZoneId metricZone = ZoneOffset.UTC;
        boolean unrestricted = visible.unrestricted();
        List<String> rowGrants = List.of();
        if (tool.config() instanceof ParamSqlConfig config) {
            SystemVariableResolver.requireIdentity("Tool " + name, config.getSqlTemplate());
            source = config.getDataSourceId();
        } else if (tool.toolType() == McpToolType.QUERY_METRIC && arguments.get("metric") instanceof String reference
            && content.getMetrics() != null) {
            var metric = PublishedMetricResolver.resolve(visible.metrics(content), reference);
            source = metric.dataSourceId();
            if (metric.timeZone() != null && !metric.timeZone().isBlank()) {
                try {
                    metricZone = ZoneId.of(metric.timeZone().strip());
                } catch (DateTimeException ignored) {
                    metricZone = ZoneOffset.UTC;
                }
            }
            if (!unrestricted && metric.permissionDimension() != null && !metric.permissionDimension().isBlank()) {
                rowGrants = dataGrants.findByUserIdAndGrantKeyAndDataSourceId(
                    user.getId(), metric.permissionDimension(), source).stream().map(UserDataGrantPO::getGrantValue)
                    .distinct().sorted().toList();
            }
        }
        String permissionScope = user == null ? "service-key" :
            JsonUtils.toJson(Arrays.asList(user.getName(), user.getDisplayName(), unrestricted, rowGrants,
                visible.subjects()));
        if (RequestContext.isPersonalMcpCall()) {
            permissionScope = "personal-oauth:" + user.getRole() + ":" + permissionScope;
        }
        var scope = new ToolResultCache.Scope(serviceId, versionNumber, user == null ? null : user.getId(),
            permissionScope, SnapshotCacheScope.subjects(content),
            source == null ? SnapshotCacheScope.datasources(content) : Set.of(source));
        ToolTestData data = resultCache.getOrExecute(scope, tool.toolType(), name, arguments,
            metricZone, () -> dispatcher.execute(serviceId, content, tool, arguments, deadline(callTimeoutSeconds),
                visible));
        call.success(data);
        if (tool.toolType() == McpToolType.EXECUTE_SQL || tool.toolType() == McpToolType.EXECUTE_QUERY_BATCH) {
            data = withRequestedSql(data, arguments);
        }
        return McpSchema.JSONRPCResponse.result(request.id(), toolResultConverter.toResult(data, publishedMeta(versionNumber, content)));
    }

    /**
     * The {@link System#nanoTime()} by which one execution must finish, taken when that execution starts so a
     * background cache refresh gets the full budget; null when the service sets no call timeout.
     */
    private static Long deadline(Integer callTimeoutSeconds) {
        return callTimeoutSeconds == null ? null : System.nanoTime() + TimeUnit.SECONDS.toNanos(callTimeoutSeconds);
    }

    private ToolTestData withRequestedSql(ToolTestData data, Map<String, Object> arguments) {
        if (data instanceof SqlExecution execution && arguments.get("sql") instanceof String sql) {
            return withRequestedSql(execution, sql);
        }
        if (data instanceof BatchExecution batch && arguments.get("statements") instanceof List<?> statements
            && statements.size() == batch.steps().size()) {
            var steps = new ArrayList<BatchExecution.StepResult>(statements.size());
            for (int i = 0; i < statements.size(); i++) {
                var step = batch.steps().get(i);
                if (step.success() && statements.get(i) instanceof String sql && !sql.equals(step.sql())) {
                    step = new BatchExecution.StepResult(sql, true, withRequestedSql(step.execution(), sql), null);
                }
                steps.add(step);
            }
            return new BatchExecution(steps);
        }
        return data;
    }

    private SqlExecution withRequestedSql(SqlExecution execution, String sql) {
        return sql.equals(execution.executedSql()) ? execution :
            new SqlExecution(sql, execution.results(), execution.bindings(), execution.usedParameters());
    }

    private McpSchema.JSONRPCResponse handlePromptsList(McpServiceSnapshot.SnapshotContent content,
                                                        McpSchema.JSONRPCRequest request) {
        return McpSchema.JSONRPCResponse.result(request.id(),
            McpSchema.ListPromptsResult.builder(promptDefinitionConverter.list(content)).build());
    }

    private McpSchema.JSONRPCResponse handlePromptsGet(McpServiceSnapshot.SnapshotContent content,
                                                       McpSchema.JSONRPCRequest request) {
        McpSchema.GetPromptRequest promptReq = parseParams(request, McpSchema.GetPromptRequest.class);
        String name = promptReq == null ? null : promptReq.name();
        if (name == null || name.isBlank()) {
            return McpSchema.JSONRPCResponse.error(request.id(),
                new McpSchema.JSONRPCResponse.JSONRPCError(McpSchema.ErrorCodes.INVALID_PARAMS, "Missing required parameter: name", null));
        }
        try {
            Map<String, Object> arguments = promptReq.arguments() == null ? Map.of() : promptReq.arguments();
            McpSchema.GetPromptResult result = promptDefinitionConverter.get(content, name, arguments);
            return McpSchema.JSONRPCResponse.result(request.id(), result);
        } catch (IllegalArgumentException e) {
            return McpSchema.JSONRPCResponse.error(request.id(),
                new McpSchema.JSONRPCResponse.JSONRPCError(McpSchema.ErrorCodes.INVALID_PARAMS, e.getMessage(), null));
        } catch (ToolExecuteException e) {
            return McpSchema.JSONRPCResponse.error(request.id(),
                new McpSchema.JSONRPCResponse.JSONRPCError(McpSchema.ErrorCodes.INVALID_REQUEST, e.getMessage(),
                    Map.of("datagroup/errorCode", e.getToolError().name())));
        }
    }

    private <T> T parseParams(McpSchema.JSONRPCRequest request, Class<T> type) {
        return jsonMapper.convertValue(request.params(), type);
    }

    private McpSchema.JSONRPCResponse.JSONRPCError methodNotImplemented(String method) {
        return new McpSchema.JSONRPCResponse.JSONRPCError(McpSchema.ErrorCodes.METHOD_NOT_FOUND, "Method not found: " + method, null);
    }
}
