package com.dati.mcp.domain.service;

import com.dati.mcp.domain.model.McpResolvedTable;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.domain.model.param.QueryMetricArgs;
import com.dati.mcp.server.pojo.MetricInspection.JoinPath;
import com.dati.mcp.server.pojo.MetricInspection.JoinPlan;
import com.dati.mcp.server.pojo.MetricInspection.JoinRejection;
import com.dati.mcp.server.pojo.MetricInspection.JoinRejectionCode;
import com.dati.semantic.domain.model.MetricDimension;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

final class StructuredMetricSqlBuilder {
    static final String START_TIME = "start_time";
    static final String END_TIME = "end_time";
    private static final String BUCKET = "bucket_start";
    private static final String VALUE = "metric_value";
    private static final String WINDOW_BOUND_FORMAT =
        " must be an ISO date (yyyy-MM-dd) or timestamp (yyyy-MM-dd HH:mm:ss, optional UTC offset)";

    private StructuredMetricSqlBuilder() {
    }

    static boolean isStructured(McpServiceSnapshot.MetricDraft metric) {
        return hasMeasure(metric) && metric.factTableName() != null && !metric.factTableName().isBlank();
    }

    static boolean hasMeasure(McpServiceSnapshot.MetricDraft metric) {
        if (metric.measureExpression() != null && !metric.measureExpression().isBlank()) {
            return true;
        }
        return metric.numeratorExpression() != null && !metric.numeratorExpression().isBlank()
            && metric.denominatorExpression() != null && !metric.denominatorExpression().isBlank();
    }

    static List<String> availableGrains(McpServiceSnapshot.MetricDraft metric) {
        if (!isStructured(metric) || metric.timeField() == null || metric.timeField().isBlank()) return List.of();
        if (hasWindowConflict(metric)) return List.of();
        try {
            timeZone(metric);
        } catch (DateTimeException invalidZone) {
            return List.of();
        }
        String grain = metric.grain() == null ? "" : metric.grain().strip().toLowerCase(Locale.ROOT);
        return switch (grain) {
            case "month" -> List.of("month");
            case "week" -> List.of("week");
            default -> List.of("day", "week", "month");
        };
    }

    static void requireTrendGrain(McpServiceSnapshot.MetricDraft metric, QueryMetricArgs query) {
        List<String> grains = availableGrains(metric);
        if (grains.isEmpty()) {
            throw new ToolExecuteException(ToolError.PARAM_INVALID,
                "Metric " + metric.code() + " does not support trend queries; omit time_grain");
        }
        if (!grains.contains(query.timeGrain())) {
            throw new ToolExecuteException(ToolError.PARAM_INVALID, "time_grain " + query.timeGrain()
                + " is not available for metric " + metric.code() + "; available: " + String.join(", ", grains));
        }
    }

    static boolean hasTimeWindow(McpServiceSnapshot.MetricDraft metric, Map<String, Object> arguments) {
        return !hasPermissionWindowConflict(metric) && (
            (arguments.get(START_TIME) != null && hasImplicitTimeBound(metric, START_TIME))
                || (arguments.get(END_TIME) != null && hasImplicitTimeBound(metric, END_TIME)));
    }

    /** A mapped business dimension uses its own filter; permission-bound names retain their existing contract. */
    static boolean hasImplicitTimeBound(McpServiceSnapshot.MetricDraft metric, String name) {
        return metric.timeField() != null && !metric.timeField().isBlank()
            && (hasPermissionWindowConflict(metric)
                || metric.dimensionMappings().stream().noneMatch(dimension -> name.equals(dimension.getName())));
    }

    static void applyTimeWindow(McpServiceSnapshot.MetricDraft metric, QueryMetricArgs query, Map<String, Object> arguments,
                                boolean timestamp) {
        ZoneId zone;
        try {
            zone = timeZone(metric);
        } catch (DateTimeException e) {
            throw new ToolExecuteException(ToolError.PARAM_INVALID, "Metric time zone is invalid");
        }
        boolean trend = query.timeGrain() != null;
        Map<String, Object> supplied = trend ? query.arguments() : arguments;
        Object startValue = hasImplicitTimeBound(metric, START_TIME) ? supplied.get(START_TIME) : null;
        Object endValue = hasImplicitTimeBound(metric, END_TIME) ? supplied.get(END_TIME) : null;
        LocalDateTime start = trend || startValue != null ? windowBound(startValue, START_TIME, zone, timestamp) : null;
        LocalDateTime end = trend || endValue != null ? windowBound(endValue, END_TIME, zone, timestamp) : null;
        if (start != null && end != null && !start.isBefore(end)) {
            throw new ToolExecuteException(ToolError.PARAM_INVALID, "start_time must be before end_time");
        }
        if (start != null) arguments.put(START_TIME, timestamp ? epochSeconds(start) : start);
        if (end != null) arguments.put(END_TIME, timestamp ? epochSeconds(end) : end);
    }

    private static BigDecimal epochSeconds(LocalDateTime utc) {
        BigDecimal seconds = BigDecimal.valueOf(utc.toEpochSecond(ZoneOffset.UTC));
        return utc.getNano() == 0 ? seconds : seconds.add(BigDecimal.valueOf(utc.getNano(), 9));
    }

    static String mysqlTimeZone(McpServiceSnapshot.MetricDraft metric, QueryMetricArgs query) {
        ZoneId zone = timeZone(metric).normalized();
        if (zone instanceof ZoneOffset offset) return mysqlOffset(offset, zone.getId());
        var rules = zone.getRules();
        if (!rules.getTransitionRules().isEmpty()) return zone.getId();
        try {
            var start = windowBound(query.arguments().get(START_TIME), START_TIME, zone, true).toInstant(ZoneOffset.UTC);
            var end = windowBound(query.arguments().get(END_TIME), END_TIME, zone, true).toInstant(ZoneOffset.UTC);
            var next = rules.nextTransition(start);
            if (next == null || !next.getInstant().isBefore(end)) {
                return mysqlOffset(rules.getOffset(start), zone.getId());
            }
        } catch (ToolExecuteException ignored) {
            // The column type determines whether local bounds must resolve to instants.
        }
        return zone.getId();
    }

    private static String mysqlOffset(ZoneOffset offset, String zoneId) {
        int seconds = offset.getTotalSeconds();
        if (seconds % 60 != 0 || seconds < -50_340 || seconds > 50_400) return zoneId;
        return seconds == 0 ? "+00:00" : offset.getId();
    }

    private static boolean hasWindowConflict(McpServiceSnapshot.MetricDraft metric) {
        return hasPermissionWindowConflict(metric)
            || metric.dimensionMappings().stream().anyMatch(d -> START_TIME.equals(d.getName()) || END_TIME.equals(d.getName()));
    }

    private static boolean hasPermissionWindowConflict(McpServiceSnapshot.MetricDraft metric) {
        return START_TIME.equals(metric.permissionDimension()) || END_TIME.equals(metric.permissionDimension());
    }

    private static ZoneId timeZone(McpServiceSnapshot.MetricDraft metric) {
        String zone = metric.timeZone();
        return ZoneId.of(zone == null || zone.isBlank() ? "UTC" : zone.strip());
    }

    private static LocalDateTime windowBound(Object value, String field, ZoneId zone, boolean timestamp) {
        if (value == null) {
            throw new ToolExecuteException(ToolError.PARAM_INVALID, field + " is required; pass start_time (inclusive) "
                + "and end_time (exclusive), for example 2026-05-01 and 2026-06-01 for May 2026");
        }
        if (!(value instanceof String text)) {
            throw new ToolExecuteException(ToolError.PARAM_INVALID, field + WINDOW_BOUND_FORMAT);
        }
        String iso = text.strip().replace(' ', 'T');
        try {
            return OffsetDateTime.parse(iso).atZoneSameInstant(timestamp ? ZoneOffset.UTC : zone).toLocalDateTime();
        } catch (DateTimeParseException ignored) {
            LocalDateTime local;
            try {
                local = iso.contains("T") ? LocalDateTime.parse(iso) : LocalDate.parse(iso).atStartOfDay();
            } catch (DateTimeParseException e) {
                throw new ToolExecuteException(ToolError.PARAM_INVALID, field + WINDOW_BOUND_FORMAT);
            }
            if (!timestamp) return local;
            var offsets = zone.getRules().getValidOffsets(local);
            if (offsets.size() != 1) {
                throw new ToolExecuteException(ToolError.PARAM_INVALID, field + " needs an explicit UTC offset at this time zone transition");
            }
            return LocalDateTime.ofInstant(local.toInstant(offsets.getFirst()), ZoneOffset.UTC);
        }
    }

    static boolean conflictsWithOutputColumn(String dimension, boolean timeBucket) {
        return VALUE.equalsIgnoreCase(dimension) || (timeBucket && BUCKET.equalsIgnoreCase(dimension));
    }

    static List<String> projectedDimensions(QueryMetricArgs query) {
        return query.dimensions().stream().distinct().toList();
    }

    static String build(McpServiceSnapshot.MetricDraft metric, QueryMetricArgs query, Integer rowLimit, boolean timestamp,
                        String timestampZone,
                        List<McpServiceSnapshot.TableRelationDraft> relations, Map<String, Object> arguments) {
        List<String> selectedDimensions = projectedDimensions(query);
        String measureExpression = effectiveMeasure(metric);
        for (String expression : new String[]{metric.measureExpression(), metric.numeratorExpression(), metric.denominatorExpression()}) {
            if (expression != null && (expression.contains(";") || expression.contains("--")
                || expression.contains("/*") || expression.contains("*/"))) {
                throw new ToolExecuteException(ToolError.PARAM_INVALID, "measure expressions must be single SQL expressions");
            }
        }
        Map<String, MetricDimension> mappings = dimensionMappings(metric);

        Set<String> activeDimensionNames = new LinkedHashSet<>();
        for (String dimension : selectedDimensions) {
            MetricDimension mapping = mappings.get(dimension);
            if (mapping == null) {
                throw new ToolExecuteException(ToolError.PARAM_INVALID,
                    "No structured table/column mapping for dimension " + dimension + " in metric " + metric.code());
            }
            activeDimensionNames.add(dimension);
        }
        for (Map.Entry<String, MetricDimension> entry : mappings.entrySet()) {
            Object filter = arguments.get(entry.getKey());
            if (filter != null && !(filter instanceof String text && text.isEmpty())) {
                activeDimensionNames.add(entry.getKey());
            }
        }

        Endpoint fact = new Endpoint(metric.dataSourceId(), metric.factSchema(), metric.factTableName());
        Map<String, String> aliases = new LinkedHashMap<>();
        aliases.put(fact.key(), "f");
        List<String> joins = new ArrayList<>();
        Map<String, String> dimensionAliases = new LinkedHashMap<>();
        int joinIndex = 1;
        for (String dimensionName : activeDimensionNames) {
            MetricDimension dimension = mappings.get(dimensionName);
            validateIdentifier(dimension.getSchema(), "dimension schema");
            validateIdentifier(dimension.getTableName(), "dimension table");
            validateIdentifier(dimension.getColumn(), "dimension column");
            Endpoint endpoint = dimensionEndpoint(metric, dimension);
            String key = endpoint.key();
            String alias = aliases.get(key);
            if (alias == null) {
                alias = "d" + joinIndex++;
                aliases.put(key, alias);
                JoinResolution resolved = resolveJoin(metric, fact, endpoint, dimensionName, relations);
                if (resolved.rejection() != null) {
                    throw new ToolExecuteException(ToolError.PARAM_INVALID, resolved.rejection().message());
                }
                joins.add(buildJoin(resolved.path(), alias));
            }
            dimensionAliases.put(dimensionName, alias);
        }

        List<String> projections = new ArrayList<>();
        List<String> groups = new ArrayList<>();
        if (query.timeGrain() != null) {
            String bucket = bucketExpression(metric, query.timeGrain(), timestampZone);
            projections.add(bucket + " AS " + BUCKET);
            groups.add(bucket);
        }
        Map<String, String> selectedByLabel = new LinkedHashMap<>();
        for (String name : selectedDimensions) {
            validateIdentifier(name, "dimension name");
            if (conflictsWithOutputColumn(name, query.timeGrain() != null)) {
                throw new ToolExecuteException(ToolError.PARAM_INVALID, "Dimension name conflicts with a metric output column: "
                    + name + "; omit it from dimensions. To narrow rows, use it as a filter in arguments.");
            }
            String previousName = selectedByLabel.putIfAbsent(name.toLowerCase(Locale.ROOT), name);
            if (previousName != null) {
                throw new ToolExecuteException(ToolError.PARAM_INVALID, previousName + " and " + name
                    + " can produce the same output column label; choose one grouping. Both remain available as filters in arguments.");
            }
            String column = dimensionAliases.get(name) + "." + mappings.get(name).getColumn();
            projections.add(column + " AS " + name);
            groups.add(column);
        }
        projections.add(measureExpression + " AS " + VALUE);
        StringBuilder sql = new StringBuilder("SELECT ").append(String.join(", ", projections));
        String factTable = qualified(metric.factSchema(), metric.factTableName());
        sql.append("\nFROM ").append(firstPassFact(metric, factTable)).append(" f");
        for (String join : joins) {
            sql.append('\n').append(join);
        }

        boolean hasStartBound = hasImplicitTimeBound(metric, START_TIME);
        boolean hasEndBound = hasImplicitTimeBound(metric, END_TIME);
        boolean hasDimensionFilter = mappings.keySet().stream().anyMatch(name -> arguments.get(name) != null);
        if (hasStartBound || hasEndBound || hasDimensionFilter) {
            validateIdentifier(metric.timeField(), "time field");
            sql.append("\n{{#where}}\n");
            if (hasStartBound || hasEndBound) {
                String timeColumn = "f." + metric.timeField();
                String timeValue = timestamp ? unixTimestamp(timeColumn) : timeColumn;
                if (hasStartBound) sql.append("{{#if start_time}}AND ").append(timeValue).append(" >= {{start_time}}{{/if}}\n");
                if (hasEndBound) sql.append("{{#if end_time}}AND ").append(timeValue).append(" < {{end_time}}{{/if}}\n");
            }
            for (Map.Entry<String, MetricDimension> entry : mappings.entrySet()) {
                if (arguments.get(entry.getKey()) == null) continue;
                String alias = dimensionAliases.get(entry.getKey());
                if (alias == null) continue;
                sql.append("{{#if ").append(entry.getKey()).append("}}AND ").append(alias).append('.')
                    .append(entry.getValue().getColumn()).append(" IN ({{").append(entry.getKey()).append("}}){{/if}}\n");
            }
            sql.append("{{/where}}");
        }
        if (!groups.isEmpty()) {
            sql.append("\nGROUP BY ").append(String.join(", ", groups));
        }
        List<String> order = new ArrayList<>();
        String requestedOrderField = null;
        if (query.orderBy() != null) {
            String field = query.orderBy().field();
            String direction = query.orderBy().direction();
            if (!(VALUE.equals(field) || (query.timeGrain() != null && BUCKET.equals(field)) || selectedDimensions.contains(field))
                || !("asc".equals(direction) || "desc".equals(direction))) {
                throw new ToolExecuteException(ToolError.PARAM_INVALID, "order_by requires a selected output field and direction asc or desc");
            }
            order.add(field + ("desc".equals(direction) ? " DESC" : " ASC"));
            requestedOrderField = field;
        }
        if (query.timeGrain() != null) {
            if (!BUCKET.equals(requestedOrderField)) order.add(BUCKET + " ASC");
            for (String dimension : selectedDimensions) {
                if (!dimension.equals(requestedOrderField)) order.add(dimension + " ASC");
            }
        }
        if (!order.isEmpty()) sql.append("\nORDER BY ").append(String.join(", ", order));
        if (rowLimit != null) sql.append("\nLIMIT ").append(SqlExecutorHelper.probeRowLimit(rowLimit));
        return sql.toString();
    }

    private static String firstPassFact(McpServiceSnapshot.MetricDraft metric, String factTable) {
        var rule = metric.firstPassDedup();
        if (rule == null) {
            return factTable;
        }
        try {
            rule.validate();
        } catch (IllegalArgumentException e) {
            throw new ToolExecuteException(ToolError.PARAM_INVALID, e.getMessage());
        }
        if (metric.permissionDimension() != null && !metric.permissionDimension().isBlank()) {
            throw new ToolExecuteException(ToolError.PARAM_INVALID, "first_pass_dedup cannot rank across row permission boundaries");
        }
        String partition = rule.partitionColumns().stream().map(column -> "fp." + column).collect(java.util.stream.Collectors.joining(", "));
        String order = rule.orderColumns().stream().map(column -> "fp." + column + " ASC").collect(java.util.stream.Collectors.joining(", "));
        String eligibility = rule.eligibility() == null || rule.eligibility().isEmpty() ? "" : "\nWHERE "
            + rule.eligibility().stream().map(condition -> {
                String column = "fp." + condition.column();
                String equal = column + " = " + condition.value();
                return condition.includeNull() ? "(" + equal + " OR " + column + " IS NULL)" : equal;
            }).collect(java.util.stream.Collectors.joining(" AND "));
        return "(SELECT ranked.* FROM (SELECT fp.*, ROW_NUMBER() OVER (PARTITION BY " + partition
            + " ORDER BY " + order + ") AS __dati_first_pass_rank\nFROM " + factTable + " fp"
            + eligibility + ") ranked WHERE ranked.__dati_first_pass_rank = 1)";
    }

    private static String unixTimestamp(String column) {
        return "UNIX_TIMESTAMP(" + column + ")";
    }

    private static String bucketExpression(McpServiceSnapshot.MetricDraft metric, String grain, String timestampZone) {
        validateIdentifier(metric.timeField(), "time field");
        String column = "f." + metric.timeField();
        if (timestampZone != null) {
            column = "CONVERT_TZ(TIMESTAMPADD(SECOND, FLOOR(" + unixTimestamp(column)
                + "), '1970-01-01 00:00:00'), '+00:00', '" + timestampZone + "')";
        }
        return switch (grain) {
            case "day" -> "DATE(" + column + ")";
            case "week" -> "DATE_SUB(DATE(" + column + "), INTERVAL WEEKDAY(" + column + ") DAY)";
            case "month" -> "CAST(DATE_FORMAT(" + column + ", '%Y-%m-01') AS DATE)";
            default -> throw new ToolExecuteException(ToolError.PARAM_INVALID, "Unsupported time_grain");
        };
    }

    static String effectiveMeasure(McpServiceSnapshot.MetricDraft metric) {
        if (metric.numeratorExpression() != null && !metric.numeratorExpression().isBlank()
            && metric.denominatorExpression() != null && !metric.denominatorExpression().isBlank()) {
            return "(1.0 * (" + metric.numeratorExpression() + ")) / NULLIF((" + metric.denominatorExpression() + "), 0)";
        }
        return metric.measureExpression();
    }

    static Optional<InspectMetricExecutor.PermissionBinding> resolvePermissionBinding(McpServiceSnapshot.MetricDraft metric,
                                                                                      List<McpServiceSnapshot.TableRelationDraft> relations) {
        String name = metric.permissionDimension();
        if (!isStructured(metric) || !isIdentifier(name) || !isIdentifier(metric.factTableName())) return Optional.empty();
        var mapping = dimensionMappings(metric).get(name);
        if (mapping == null || !isIdentifier(mapping.getTableName()) || !isIdentifier(mapping.getColumn())) {
            return Optional.empty();
        }
        Endpoint fact = new Endpoint(metric.dataSourceId(), metric.factSchema(), metric.factTableName());
        Endpoint dimension = dimensionEndpoint(metric, mapping);
        if ((fact.schema() != null && !fact.schema().isBlank() && !isIdentifier(fact.schema()))
            || (dimension.schema() != null && !dimension.schema().isBlank() && !isIdentifier(dimension.schema()))
            || (!fact.matches(dimension) && resolveJoin(metric, fact, dimension, name, relations).rejection() != null)) {
            return Optional.empty();
        }
        return Optional.of(new InspectMetricExecutor.PermissionBinding(fact.table(), dimension.table(), mapping.getColumn()));
    }

    static JoinPlan inspectJoins(McpServiceSnapshot.MetricDraft metric, List<McpServiceSnapshot.TableRelationDraft> relations) {
        if (!isStructured(metric)) return new JoinPlan(List.of(), List.of());
        Endpoint fact = new Endpoint(metric.dataSourceId(), metric.factSchema(), metric.factTableName());
        Set<JoinPath> paths = new LinkedHashSet<>();
        List<JoinRejection> rejections = new ArrayList<>();
        for (MetricDimension mapping : dimensionMappings(metric).values()) {
            Endpoint dimension = dimensionEndpoint(metric, mapping);
            if (fact.matches(dimension)) continue;
            JoinResolution resolved = resolveJoin(metric, fact, dimension, mapping.getName(), relations);
            if (resolved.rejection() != null) rejections.add(resolved.rejection());
            else paths.add(resolved.path());
        }
        return new JoinPlan(List.copyOf(paths), List.copyOf(rejections));
    }

    static Map<String, MetricDimension> dimensionMappings(McpServiceSnapshot.MetricDraft metric) {
        Map<String, MetricDimension> mappings = new LinkedHashMap<>();
        for (MetricDimension dimension : metric.dimensionMappings()) {
            if (dimension.getName() != null) {
                mappings.put(dimension.getName(), dimension);
            }
        }
        return mappings;
    }

    private static Endpoint dimensionEndpoint(McpServiceSnapshot.MetricDraft metric, MetricDimension dimension) {
        String schema = dimension.getSchema();
        return new Endpoint(metric.dataSourceId(), schema == null || schema.isBlank() ? metric.factSchema() : schema,
            dimension.getTableName());
    }

    private static JoinResolution resolveJoin(McpServiceSnapshot.MetricDraft metric, Endpoint fact, Endpoint dimension,
                                              String dimensionName, List<McpServiceSnapshot.TableRelationDraft> relations) {
        List<JoinMatch> matches = relations.stream()
            .filter(relation -> Objects.equals(metric.subjectId(), relation.subjectId()))
            .map(relation -> joinMatch(relation, fact, dimension))
            .filter(Objects::nonNull)
            .toList();
        List<JoinPath> candidates = matches.stream().map(match -> match.path(fact, dimension)).toList();
        if (candidates.isEmpty()) {
            return rejected(dimensionName, JoinRejectionCode.MISSING_ONE_HOP, candidates,
                "No confirmed one-hop table relation from " + metric.factTableName() + " to " + dimension.tableName()
                    + " for metric " + metric.code());
        }
        if (candidates.size() > 1) {
            return rejected(dimensionName, JoinRejectionCode.AMBIGUOUS_ONE_HOP, candidates,
                "Multiple confirmed relations connect " + metric.factTableName() + " to " + dimension.tableName()
                    + " for metric " + metric.code() + "; keep one governed join path");
        }
        JoinPath path = candidates.getFirst();
        if ("ONE_TO_MANY".equals(path.cardinality()) || "MANY_TO_MANY".equals(path.cardinality())) {
            return rejected(dimensionName, JoinRejectionCode.FAN_OUT, candidates,
                "Relation " + metric.factTableName() + " to " + dimension.tableName()
                    + " can duplicate fact rows and cannot be used for metric aggregation");
        }
        if (!isIdentifier(path.factColumn()) || !isIdentifier(path.dimensionColumn())) {
            String label = !isIdentifier(path.factColumn()) ? "fact join column" : "dimension join column";
            return rejected(dimensionName, JoinRejectionCode.INVALID_JOIN_COLUMN, candidates,
                label + " must be an unquoted SQL identifier");
        }
        return new JoinResolution(path, null);
    }

    private static JoinResolution rejected(String dimension, JoinRejectionCode code, List<JoinPath> candidates, String message) {
        return new JoinResolution(null, new JoinRejection(dimension, code, message, candidates));
    }

    private static String buildJoin(JoinPath path, String dimensionAlias) {
        return "LEFT JOIN " + qualified(path.dimensionSchema(), path.dimensionTable()) + " " + dimensionAlias
            + " ON f." + path.factColumn() + " = " + dimensionAlias + "." + path.dimensionColumn();
    }

    private static JoinMatch joinMatch(McpServiceSnapshot.TableRelationDraft relation, Endpoint fact, Endpoint dimension) {
        Endpoint relationFact = new Endpoint(relation.factDataSourceId(), relation.factSchema(), relation.factTableName());
        Endpoint relationDimension = new Endpoint(relation.dimensionDataSourceId(), relation.dimensionSchema(), relation.dimensionTableName());
        if (fact.matches(relationFact) && dimension.matches(relationDimension)) {
            return new JoinMatch(relation, false);
        }
        if (fact.matches(relationDimension) && dimension.matches(relationFact)) {
            return new JoinMatch(relation, true);
        }
        return null;
    }

    private record JoinMatch(McpServiceSnapshot.TableRelationDraft relation, boolean reverse) {
        JoinPath path(Endpoint fact, Endpoint dimension) {
            String cardinality = relation.cardinality();
            if (reverse) {
                if ("ONE_TO_MANY".equals(cardinality)) cardinality = "MANY_TO_ONE";
                else if ("MANY_TO_ONE".equals(cardinality)) cardinality = "ONE_TO_MANY";
            }
            return new JoinPath(fact.schema(), fact.tableName(), reverse ? relation.dimensionColumn() : relation.factColumn(),
                dimension.schema(), dimension.tableName(), reverse ? relation.factColumn() : relation.dimensionColumn(), cardinality);
        }
    }

    private record JoinResolution(JoinPath path, JoinRejection rejection) {}

    private static String qualified(String schema, String table) {
        validateIdentifier(schema, "schema");
        validateIdentifier(table, "table");
        return schema == null || schema.isBlank() ? table : schema + "." + table;
    }

    private static void validateIdentifier(String value, String label) {
        if (value == null || value.isBlank()) {
            return;
        }
        if (!isIdentifier(value)) {
            throw new ToolExecuteException(ToolError.PARAM_INVALID, label + " must be an unquoted SQL identifier");
        }
    }

    private static boolean isIdentifier(String value) {
        return value != null && value.matches("[\\p{L}_][\\p{L}\\p{N}_]*");
    }

    private record Endpoint(String dataSourceId, String schema, String tableName) {
        McpResolvedTable table() {
            return new McpResolvedTable(dataSourceId, schema, tableName);
        }

        String key() {
            return lower(schema) + "|" + lower(tableName);
        }

        boolean matches(Endpoint other) {
            return Objects.equals(dataSourceId, other.dataSourceId)
                && Objects.equals(lower(schema), lower(other.schema))
                && Objects.equals(lower(tableName), lower(other.tableName));
        }

        private static String lower(String value) {
            return value == null ? null : value.toLowerCase(Locale.ROOT);
        }
    }
}
