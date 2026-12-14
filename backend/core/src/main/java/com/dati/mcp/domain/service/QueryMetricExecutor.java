package com.dati.mcp.domain.service;

import com.dati.common.JsonUtils;
import com.dati.common.template.HandlebarsStyleParser;
import com.dati.common.template.PreparedSql.ParameterUse;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.ToolConfig;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.domain.model.ToolParameter;
import com.dati.mcp.domain.model.param.QueryMetricArgs;
import com.dati.mcp.server.pojo.MetricExecution;
import com.dati.mcp.server.pojo.SqlExecution;
import com.dati.mcp.server.pojo.StatementResult;
import com.dati.mcp.server.pojo.ToolTestData;
import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.permission.domain.service.PermissionService;
import com.dati.permission.repository.dao.UserDataGrantDAO;
import com.dati.permission.repository.po.UserDataGrantPO;
import com.dati.semantic.domain.model.MetricParameter;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Component
public class QueryMetricExecutor implements ToolExecutor {

    private final HandlebarsStyleParser templates = new HandlebarsStyleParser();
    private final ParameterizedSqlExecutor parameterizedSqlExecutor;
    private final UserDataGrantDAO userDataGrantDAO;
    private final PermissionService permissionService;
    private final MetricTrendTime trendTime;

    public QueryMetricExecutor(ParameterizedSqlExecutor parameterizedSqlExecutor,
                               UserDataGrantDAO userDataGrantDAO,
                               PermissionService permissionService,
                               MetricTrendTime trendTime) {
        this.parameterizedSqlExecutor = parameterizedSqlExecutor;
        this.userDataGrantDAO = userDataGrantDAO;
        this.permissionService = permissionService;
        this.trendTime = trendTime;
    }

    @Override
    public McpToolType getToolType() {
        return McpToolType.QUERY_METRIC;
    }

    @Override
    public ToolTestData execute(ToolExecutionContext ctx) {
        QueryMetricArgs args = ctx.args(QueryMetricArgs.class);
        McpServiceSnapshot.MetricDraft metric = PublishedMetricResolver.resolve(ctx.metrics(), args.metric());
        validateDimensions(metric, args.dimensions());
        if (args.arguments().containsKey("dimensions")) {
            throw new ToolExecuteException(ToolError.PARAM_INVALID,
                "Pass dimensions in the top-level dimensions field, not inside arguments");
        }
        String sqlTemplate = metric.sqlTemplate();
        boolean structured = StructuredMetricSqlBuilder.isStructured(metric);
        Map<String, String> accepted = acceptedArguments(metric, structured);
        List<String> unknown = args.arguments().keySet().stream().filter(name -> !accepted.containsKey(name)).sorted().toList();
        if (!unknown.isEmpty()) {
            throw new ToolExecuteException(ToolError.PARAM_INVALID, "Unknown arguments for metric " + metric.code()
                + ": " + String.join(", ", unknown) + ". " + describeArguments(metric, accepted));
        }
        boolean trend = args.timeGrain() != null;
        if (!structured && (trend || args.orderBy() != null || args.limit() != null)) {
            throw new ToolExecuteException(ToolError.PARAM_INVALID, "time_grain, order_by, and limit require a structured metric");
        }
        if (args.limit() != null && (args.limit() < 1 || args.limit() > QueryMetricArgs.MAX_LIMIT)) {
            throw new ToolExecuteException(ToolError.PARAM_INVALID, "limit must be between 1 and " + QueryMetricArgs.MAX_LIMIT);
        }
        Integer rowLimit = trend || args.limit() != null
            ? Math.min(metric.maxRows(), args.limit() == null ? QueryMetricArgs.MAX_LIMIT : args.limit())
            : null;
        Map<String, Object> argumentsWithDefaults = new HashMap<>(args.arguments());
        // Only optional user parameters can supply defaults. The permission dimension is resolved by row grants.
        metric.parameters().forEach(parameter -> {
            if (parameter.isRequired() || parameter.getName().equals(metric.permissionDimension())) {
                return;
            }
            if (parameter.getDefaultValue() != null && argumentsWithDefaults.get(parameter.getName()) == null) {
                argumentsWithDefaults.put(parameter.getName(), parameter.getDefaultValue());
            }
        });
        boolean temporalWindow = structured && (trend || StructuredMetricSqlBuilder.hasTimeWindow(metric, argumentsWithDefaults));
        boolean grantFiltered = false;
        if (structured) {
            if (metric.firstPassDedup() != null) {
                trendTime.requireFirstPassSupport(metric);
            }
            grantFiltered = enforceRowPermission(metric, argumentsWithDefaults);
            var planner = new MetricJoinPlanner(metric, ctx.relations(), ctx.ontology(),
                MetricJoinPlanner.scope(metric, ctx.scopeItems()));
            if (metric.permissionDimension() != null && !metric.permissionDimension().isBlank()
                && planner.permissionBinding().isEmpty()) {
                throw new ToolExecuteException(ToolError.ROW_PERMISSION_DENIED, "Metric permission path unavailable");
            }
            if (trend) StructuredMetricSqlBuilder.requireTrendGrain(metric, args);
            String mysqlZone = trend ? StructuredMetricSqlBuilder.mysqlTimeZone(metric, args) : null;
            boolean timestamp = temporalWindow && trendTime.isTimestamp(metric, mysqlZone, ctx.deadlineNanos());
            if (temporalWindow) {
                StructuredMetricSqlBuilder.applyTimeWindow(metric, args, argumentsWithDefaults, timestamp);
            }
            sqlTemplate = StructuredMetricSqlBuilder.build(metric, args, rowLimit, timestamp, timestamp ? mysqlZone : null,
                planner, argumentsWithDefaults);
        }
        if (containsRawPlaceholder(sqlTemplate)) {
            throw new ToolExecuteException(ToolError.PARAM_INVALID,
                "Metric SQL templates must use bound placeholders only; raw placeholders are not executable through query_metric");
        }
        SystemVariableResolver.requireIdentity("Metric " + metric.code(), sqlTemplate);

        Map<String, Object> parameters = new HashMap<>(args.arguments());
        if (temporalWindow) {
            for (String name : List.of(StructuredMetricSqlBuilder.START_TIME, StructuredMetricSqlBuilder.END_TIME)) {
                if (argumentsWithDefaults.containsKey(name)) parameters.put(name, argumentsWithDefaults.get(name));
            }
        }
        // Row permission enforcement rewrites the permission-dimension filter in
        // argumentsWithDefaults; the enforced values must reach the executed parameters.
        if (metric.permissionDimension() != null && argumentsWithDefaults.containsKey(metric.permissionDimension())) {
            parameters.put(metric.permissionDimension(), argumentsWithDefaults.get(metric.permissionDimension()));
        }
        List<String> dimensions = structured ? StructuredMetricSqlBuilder.projectedDimensions(args) : args.dimensions();
        if (!dimensions.isEmpty()) {
            parameters.put("dimensions", dimensions);
        }

        ToolConfig.ParamSqlConfig config = new ToolConfig.ParamSqlConfig();
        config.setDataSourceId(metric.dataSourceId());
        config.setSqlTemplate(sqlTemplate);
        List<ToolParameter> toolParameters = new java.util.ArrayList<>(
            metric.parameters().stream().map(this::toToolParameter).toList());
        if (structured) {
            addImplicitTimeParameter(toolParameters, "start_time");
            addImplicitTimeParameter(toolParameters, "end_time");
        }
        config.setParameters(toolParameters);
        config.setTimeout(metric.timeout());
        config.setMaxRows(rowLimit == null ? metric.maxRows() : rowLimit);

        ToolExecutionContext delegated = new ToolExecutionContext(
            ctx.serviceId(), McpToolType.PARAMETERIZED_SQL, config, parameters, ctx.scopeItems(),
            List.of(), List.of(), ctx.deadlineNanos());
        SqlExecution execution;
        try {
            execution = (SqlExecution) parameterizedSqlExecutor.execute(delegated);
        } catch (ToolExecuteException e) {
            throw switch (e.getToolError()) {
                case PARAM_MISSING, PARAM_INVALID -> e.withDetail(". " + describeArguments(metric, accepted));
                case SQL_EXECUTION_ERROR -> e.withDetail(" (metric " + metric.code() + ", arguments "
                    + JsonUtils.toJson(args.arguments()) + "; check argument names and formats with inspect_metric)");
                default -> e;
            };
        }
        if (grantFiltered) {
            execution = new SqlExecution(execution.executedSql(), execution.results().stream()
                .map(result -> result instanceof StatementResult.SelectResult select ? select.withRowFiltered(true) : result)
                .toList(), execution.bindings(), execution.usedParameters());
        }

        MetricExecution.MetricInfo info = new MetricExecution.MetricInfo(
            metric.metricId(), metric.subjectId(), metric.code(), metric.name(), metric.description(), metric.owner(),
            metric.grain(), metric.timeField(), metric.timeZone(), metric.allowedDimensions(), metric.revision());
        return new MetricExecution(info, parameters, dimensions, execution, args.timeGrain(),
            boundPublishedDefaults(metric, args, execution.usedParameters()),
            replayArguments(metric, args, parameters, execution.usedParameters(), temporalWindow, dimensions));
    }

    private Map<String, String> boundPublishedDefaults(McpServiceSnapshot.MetricDraft metric, QueryMetricArgs args,
                                                       Map<String, ParameterUse> used) {
        Map<String, String> defaults = new LinkedHashMap<>();
        for (MetricParameter parameter : metric.parameters()) {
            String name = parameter.getName();
            if (parameter.isRequired() || name == null || "dimensions".equals(name) || name.equals(metric.permissionDimension())
                || SystemVariableResolver.isSystemVariable(name) || args.arguments().get(name) != null
                || parameter.getDefaultValue() == null || used.get(name) != ParameterUse.VALUE) {
                continue;
            }
            defaults.put(name, parameter.getDefaultValue());
        }
        return defaults;
    }

    private QueryMetricArgs replayArguments(McpServiceSnapshot.MetricDraft metric, QueryMetricArgs args,
                                             Map<String, Object> executed, Map<String, ParameterUse> used,
                                             boolean temporalWindow, List<String> dimensions) {
        Set<String> required = new HashSet<>(used.keySet());
        metric.parameters().stream().filter(MetricParameter::isRequired)
            .map(MetricParameter::getName).forEach(required::add);
        if (temporalWindow) {
            required.add(StructuredMetricSqlBuilder.START_TIME);
            required.add(StructuredMetricSqlBuilder.END_TIME);
        }

        Map<String, Object> replay = new HashMap<>();
        for (var input : args.arguments().entrySet()) {
            String name = input.getKey();
            if (!required.contains(name) || SystemVariableResolver.isSystemVariable(name) || input.getValue() == null) {
                continue;
            }
            // Keep caller-supplied time bounds (before timezone conversion) and never persist implicit row grants.
            Object value;
            if (name.equals(metric.permissionDimension())) {
                value = executed.get(name);
            } else if (!requiredTimeBound(name, temporalWindow) && used.get(name) != ParameterUse.VALUE) {
                // Only the condition outcome (or the required parameter's presence) affected execution.
                value = used.get(name) == ParameterUse.EMPTY ? "" : true;
            } else {
                value = input.getValue();
            }
            if (!replayScalar(value) && !(value instanceof List<?> list && list.stream().allMatch(this::replayScalar))) {
                return null;
            }
            replay.put(name, value);
        }
        return new QueryMetricArgs(metric.metricId(), replay, dimensions, args.timeGrain(), args.orderBy(), args.limit());
    }

    private boolean requiredTimeBound(String name, boolean temporalWindow) {
        return temporalWindow && (name.equals(StructuredMetricSqlBuilder.START_TIME) || name.equals(StructuredMetricSqlBuilder.END_TIME));
    }

    private boolean replayScalar(Object value) {
        return value instanceof String || value instanceof Number || value instanceof Boolean;
    }

    /**
     * Intersects the caller's requested filter values for the permission dimension with the
     * caller's data grants and forces the result into the query arguments, so rows outside the
     * grants can never be read. Admins and system contexts are exempt; a service-key call, which
     * identifies no user, is refused.
     *
     * @return true when the grants narrowed what the caller asked for
     */
    private boolean enforceRowPermission(McpServiceSnapshot.MetricDraft metric, Map<String, Object> arguments) {
        String dimension = metric.permissionDimension();
        if (dimension == null || dimension.isBlank()) {
            return false;
        }
        if (RequestContext.isServiceKeyCall()) {
            throw new ToolExecuteException(ToolError.USER_IDENTITY_REQUIRED,
                "Metric " + metric.code() + " (permission dimension " + dimension + ")");
        }
        User user = RequestContext.getUser();
        if (user == null || permissionService.isAdmin(user.getName())) {
            return false;
        }
        List<String> granted = userDataGrantDAO.findByUserIdAndGrantKeyAndDataSourceId(user.getId(), dimension, metric.dataSourceId()).stream()
            .map(UserDataGrantPO::getGrantValue).distinct().toList();
        if (granted.isEmpty()) {
            throw new ToolExecuteException(ToolError.ROW_PERMISSION_DENIED, dimension);
        }
        Object requested = arguments.get(dimension);
        if (requested == null) {
            arguments.put(dimension, granted);
            return true;
        }
        List<String> requestedValues = requested instanceof List<?> list
            ? list.stream().map(String::valueOf).toList()
            : List.of(String.valueOf(requested));
        List<String> effective = requestedValues.stream().filter(granted::contains).toList();
        if (effective.isEmpty()) {
            throw new ToolExecuteException(ToolError.ROW_PERMISSION_DENIED, dimension);
        }
        arguments.put(dimension, effective);
        return effective.size() < requestedValues.size();
    }

    private void validateDimensions(McpServiceSnapshot.MetricDraft metric, List<String> dimensions) {
        if (dimensions.isEmpty()) {
            return;
        }
        Set<String> allowed = new HashSet<>(metric.allowedDimensions());
        List<String> invalid = dimensions.stream().filter(dimension -> !allowed.contains(dimension)).toList();
        if (!invalid.isEmpty()) {
            throw new ToolExecuteException(ToolError.PARAM_INVALID,
                "Dimensions are not allowed for metric " + metric.code() + ": " + String.join(", ", invalid)
                    + (metric.allowedDimensions().isEmpty() ? "; this metric has no dimensions"
                    : "; allowed dimensions: " + String.join(", ", metric.allowedDimensions())));
        }
    }

    /**
     * Argument names a caller may pass for this metric, each with a short description: structured metrics take
     * dimension filters and the time window, template metrics take their template variables; declared
     * parameters are accepted for both. System variables are resolved server-side and never accepted.
     */
    private Map<String, String> acceptedArguments(McpServiceSnapshot.MetricDraft metric, boolean structured) {
        Map<String, String> accepted = new LinkedHashMap<>();
        if (structured) {
            StructuredMetricSqlBuilder.dimensionMappings(metric).keySet()
                .forEach(name -> accepted.put(name, "dimension filter"));
            if (StructuredMetricSqlBuilder.hasImplicitTimeBound(metric, StructuredMetricSqlBuilder.START_TIME)) {
                accepted.put(StructuredMetricSqlBuilder.START_TIME, "window start, inclusive");
            }
            if (StructuredMetricSqlBuilder.hasImplicitTimeBound(metric, StructuredMetricSqlBuilder.END_TIME)) {
                accepted.put(StructuredMetricSqlBuilder.END_TIME, "window end, exclusive");
            }
        } else if (metric.sqlTemplate() != null) {
            templates.parse(metric.sqlTemplate()).getVariables().forEach(name -> accepted.put(name, ""));
        }
        for (MetricParameter parameter : metric.parameters()) {
            if (parameter.getName() == null) continue;
            String description = parameter.getDescription() == null || parameter.getDescription().isBlank()
                ? "" : ": " + parameter.getDescription();
            accepted.put(parameter.getName(), Objects.toString(parameter.getType(), "String")
                + (parameter.isRequired() ? ", required" : "") + description);
        }
        accepted.keySet().removeIf(name -> name.equals("dimensions") || SystemVariableResolver.isSystemVariable(name));
        return accepted;
    }

    private static String describeArguments(McpServiceSnapshot.MetricDraft metric, Map<String, String> accepted) {
        if (accepted.isEmpty()) {
            return "Metric " + metric.code() + " accepts no arguments";
        }
        return "Accepted arguments for metric " + metric.code() + ": " + accepted.entrySet().stream()
            .map(entry -> entry.getValue().isEmpty() ? entry.getKey() : entry.getKey() + " (" + entry.getValue() + ")")
            .collect(Collectors.joining("; "));
    }

    private void addImplicitTimeParameter(List<ToolParameter> parameters, String name) {
        boolean exists = parameters.stream().anyMatch(parameter -> name.equals(parameter.getName()));
        if (!exists) {
            parameters.add(new ToolParameter(name, "DateTime", false, null, "Structured metric time range bound"));
        }
    }

    public static boolean containsRawPlaceholder(String template) {
        if (template == null) {
            return false;
        }
        for (int i = 0; i + 2 < template.length(); i++) {
            if (template.charAt(i) == '{' && template.charAt(i + 1) == '{' && template.charAt(i + 2) == '{'
                && (i == 0 || template.charAt(i - 1) != '\\')) {
                return true;
            }
        }
        return false;
    }

    private ToolParameter toToolParameter(MetricParameter parameter) {
        return new ToolParameter(parameter.getName(), parameter.getType(), parameter.isRequired(),
            parameter.getDefaultValue(), parameter.getDescription());
    }
}
