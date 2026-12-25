package com.dati.mcp.domain.service;

import com.dati.datasource.domain.model.DataSource;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.db.DbType;
import com.dati.db.JdbcConnector;
import com.dati.db.JdbcFailures;
import com.dati.db.analysis.TableRef;
import com.dati.db.execution.QueryExecutionPipeline;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.domain.model.param.SearchObjectsArgs;
import com.dati.mcp.server.pojo.DbObjectSearch;
import com.dati.mcp.server.pojo.DbObjectSearch.DbObject;
import com.dati.mcp.server.pojo.ToolTestData;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Searches the tables, views, routines, triggers, and events of one schema of a MySQL data source through
 * INFORMATION_SCHEMA and returns their names, summaries, or SHOW CREATE statements. The schema must be in the service
 * data scope: either a schema-wide entry or the schema of a scoped table. Tables and views are further limited to the
 * scoped tables, and triggers to the scoped table they are defined on. Routines and events are visible for every scoped
 * schema, including definitions that reference tables outside the scope, because their bodies are neither parsed nor
 * redacted. System schemas are never searched.
 */
@Component
public class SearchObjectsExecutor implements ToolExecutor {

    private static final Set<String> SYSTEM_SCHEMAS = Set.of("information_schema", "mysql", "performance_schema", "sys");
    private static final int MAX_DDL_OBJECTS = 10;
    private static final int TIMEOUT_SECONDS = 15;

    private final ScopeValidator scopeValidator;
    private final DataSourceService dataSourceService;

    public SearchObjectsExecutor(ScopeValidator scopeValidator, DataSourceService dataSourceService) {
        this.scopeValidator = scopeValidator;
        this.dataSourceService = dataSourceService;
    }

    @Override
    public McpToolType getToolType() {
        return McpToolType.SEARCH_OBJECTS;
    }

    @Override
    public ToolTestData execute(ToolExecutionContext ctx) {
        SearchObjectsArgs args = ctx.args(SearchObjectsArgs.class);
        scopeValidator.validateDataSource(ctx.scopeItems(), args.dataSourceId());
        DataSource source = dataSourceService.getDataSourceInternal(args.dataSourceId())
            .orElseThrow(() -> new ToolExecuteException(ToolError.DATA_SOURCE_NOT_FOUND, args.dataSourceId()));
        if (source.getType() != DbType.MYSQL) {
            throw new ToolExecuteException(ToolError.PARAM_INVALID, "search_objects supports MySQL data sources only; "
                + args.dataSourceId() + " is " + source.getType());
        }
        String requestedSchema = blankToNull(args.schema());
        if (requestedSchema != null) {
            rejectSystemSchema(requestedSchema);
        }
        Set<String> searchableSchemas = searchableSchemas(ctx.scopeItems(), source.getId());
        if (requestedSchema != null && !searchableSchemas.contains(requestedSchema)) {
            throw schemaOutsideScope(requestedSchema);
        }
        Long deadline = ctx.deadlineNanos();
        try (Connection connection = QueryExecutionPipeline.openReadOnlyConnection(source.getId(), new JdbcConnector(source))) {
            String configuredSchema = blankToNull(source.getDefaultSchema());
            String defaultSchema = configuredSchema != null ? configuredSchema : connection.getCatalog();
            String schema = requestedSchema != null ? requestedSchema : defaultSchema;
            if (schema == null) {
                throw new ToolExecuteException(ToolError.PARAM_INVALID,
                    "schema is required because data source " + args.dataSourceId() + " has no default schema");
            }
            if (requestedSchema == null) {
                rejectSystemSchema(schema);
            }
            if (!searchableSchemas.contains(schema)) {
                throw schemaOutsideScope(schema);
            }

            List<DbObject> matches = list(connection, args.objectType(), schema, likePattern(args.pattern()), deadline);
            if ("table".equals(args.objectType()) || "view".equals(args.objectType())) {
                matches = matches.stream()
                    .filter(object -> inScope(ctx.scopeItems(), source.getId(), object))
                    .toList();
            } else if ("trigger".equals(args.objectType())) {
                matches = matches.stream()
                    .filter(object -> triggerInScope(ctx.scopeItems(), source.getId(), object))
                    .toList();
            }
            boolean fullDdl = "full_ddl".equals(args.detailLevel());
            int limit = fullDdl ? Math.min(args.limit(), MAX_DDL_OBJECTS) : args.limit();
            int from = Math.min(args.offset(), matches.size());
            List<DbObject> page = matches.subList(from, Math.min(from + limit, matches.size()));

            List<DbObject> objects = new ArrayList<>(page.size());
            if ("names".equals(args.detailLevel())) {
                page.forEach(object -> objects.add(DbObject.named(object.schema(), object.name(), object.type())));
            } else {
                boolean routines = "routine".equals(args.objectType());
                Map<String, String> parameters = routines ? routineParameters(connection, schema, page, deadline) : Map.of();
                for (DbObject object : page) {
                    DbObject described = !routines ? object
                        : object.withParameters(parameters.getOrDefault(routineKey(object.name(), object.type()), ""));
                    objects.add(fullDdl ? withDdl(connection, described, deadline) : described);
                }
            }
            return new DbObjectSearch(schema, args.objectType(), args.detailLevel(), matches.size(), args.offset(),
                List.copyOf(objects));
        } catch (SQLException e) {
            if (JdbcFailures.isConnectionFailure(e)) {
                throw new ToolExecuteException(ToolError.DATA_SOURCE_UNAVAILABLE);
            }
            throw new ToolExecuteException(ToolError.SQL_EXECUTION_ERROR, e.getMessage());
        }
    }

    private static List<DbObject> list(Connection connection, String objectType, String schema, String like,
                                       Long deadline) throws SQLException {
        String sql = switch (objectType) {
            case "table", "view" -> """
                SELECT TABLE_NAME, TABLE_COMMENT FROM INFORMATION_SCHEMA.TABLES
                WHERE TABLE_SCHEMA = ? AND TABLE_TYPE = ?
                  AND (LOWER(TABLE_NAME) LIKE ? ESCAPE '!'
                       OR (TABLE_TYPE = 'BASE TABLE' AND LOWER(TABLE_COMMENT) LIKE ? ESCAPE '!'))
                ORDER BY TABLE_NAME""";
            case "routine" -> """
                SELECT ROUTINE_NAME, ROUTINE_TYPE, ROUTINE_COMMENT, DTD_IDENTIFIER FROM INFORMATION_SCHEMA.ROUTINES
                WHERE ROUTINE_SCHEMA = ?
                  AND (LOWER(ROUTINE_NAME) LIKE ? ESCAPE '!' OR LOWER(ROUTINE_COMMENT) LIKE ? ESCAPE '!')
                ORDER BY ROUTINE_NAME, ROUTINE_TYPE""";
            case "trigger" -> """
                SELECT TRIGGER_NAME, EVENT_OBJECT_TABLE, ACTION_TIMING, EVENT_MANIPULATION FROM INFORMATION_SCHEMA.TRIGGERS
                WHERE TRIGGER_SCHEMA = ?
                  AND (LOWER(TRIGGER_NAME) LIKE ? ESCAPE '!' OR LOWER(EVENT_OBJECT_TABLE) LIKE ? ESCAPE '!')
                ORDER BY TRIGGER_NAME""";
            case "event" -> """
                SELECT EVENT_NAME, EVENT_COMMENT, STATUS, EVENT_TYPE, EXECUTE_AT, INTERVAL_VALUE, INTERVAL_FIELD,
                       STARTS, ENDS, TIME_ZONE
                FROM INFORMATION_SCHEMA.EVENTS
                WHERE EVENT_SCHEMA = ?
                  AND (LOWER(EVENT_NAME) LIKE ? ESCAPE '!' OR LOWER(EVENT_COMMENT) LIKE ? ESCAPE '!')
                ORDER BY EVENT_NAME""";
            default -> throw new ToolExecuteException(ToolError.PARAM_INVALID, "object_type " + objectType);
        };
        List<DbObject> objects = new ArrayList<>();
        try (var statement = connection.prepareStatement(sql)) {
            statement.setQueryTimeout(timeout(deadline));
            int index = 1;
            statement.setString(index++, schema);
            if ("table".equals(objectType) || "view".equals(objectType)) {
                statement.setString(index++, "table".equals(objectType) ? "BASE TABLE" : "VIEW");
            }
            statement.setString(index++, like);
            statement.setString(index, like);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    objects.add(object(objectType, schema, rows));
                }
            }
        }
        return objects;
    }

    private static DbObject object(String objectType, String schema, ResultSet row) throws SQLException {
        return switch (objectType) {
            case "table" -> new DbObject(schema, row.getString(1), "TABLE", blankToNull(row.getString(2)),
                null, null, null, null, null, null, null, null);
            case "view" -> DbObject.named(schema, row.getString(1), "VIEW");
            case "routine" -> new DbObject(schema, row.getString(1), row.getString(2), blankToNull(row.getString(3)),
                null, row.getString(4), null, null, null, null, null, null);
            case "trigger" -> new DbObject(schema, row.getString(1), "TRIGGER", null, null, null, row.getString(2),
                row.getString(3) + " " + row.getString(4), null, null, null, null);
            default -> new DbObject(schema, row.getString(1), "EVENT", blankToNull(row.getString(2)), null, null, null,
                null, eventSchedule(row), row.getString(3), null, null);
        };
    }

    /** MySQL's ON SCHEDULE wording, e.g. {@code EVERY 1 DAY STARTS 2030-01-01 00:00:00 ENDS ... (time zone SYSTEM)}. */
    private static String eventSchedule(ResultSet row) throws SQLException {
        StringBuilder schedule = new StringBuilder();
        if ("ONE TIME".equals(row.getString(4))) {
            schedule.append("AT ").append(row.getString(5));
        } else {
            schedule.append("EVERY ").append(row.getString(6)).append(' ').append(row.getString(7));
            if (row.getString(8) != null) {
                schedule.append(" STARTS ").append(row.getString(8));
            }
            if (row.getString(9) != null) {
                schedule.append(" ENDS ").append(row.getString(9));
            }
        }
        return schedule.append(" (time zone ").append(row.getString(10)).append(')').toString();
    }

    /** Parameter lists of the given routines keyed by {@link #routineKey}, e.g. {@code IN p_org int, IN bill varchar(50)}. */
    private static Map<String, String> routineParameters(Connection connection, String schema, List<DbObject> routines,
                                                         Long deadline) throws SQLException {
        if (routines.isEmpty()) {
            return Map.of();
        }
        String sql = "SELECT SPECIFIC_NAME, ROUTINE_TYPE, PARAMETER_MODE, PARAMETER_NAME, DTD_IDENTIFIER"
            + " FROM INFORMATION_SCHEMA.PARAMETERS WHERE SPECIFIC_SCHEMA = ? AND ORDINAL_POSITION > 0"
            + " AND SPECIFIC_NAME IN (" + String.join(", ", Collections.nCopies(routines.size(), "?")) + ")"
            + " ORDER BY SPECIFIC_NAME, ROUTINE_TYPE, ORDINAL_POSITION";
        Map<String, String> parameters = new HashMap<>();
        try (var statement = connection.prepareStatement(sql)) {
            statement.setQueryTimeout(timeout(deadline));
            statement.setString(1, schema);
            for (int i = 0; i < routines.size(); i++) {
                statement.setString(i + 2, routines.get(i).name());
            }
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    String mode = rows.getString(3);
                    String parameter = (mode == null ? "" : mode + " ") + rows.getString(4) + " " + rows.getString(5);
                    parameters.merge(routineKey(rows.getString(1), rows.getString(2)), parameter,
                        (first, next) -> first + ", " + next);
                }
            }
        }
        return parameters;
    }

    /** Adds the SHOW CREATE statement; a definition the connection user may not read leaves ddl empty with an error. */
    private static DbObject withDdl(Connection connection, DbObject object, Long deadline) throws SQLException {
        String column = switch (object.type()) {
            case "TABLE" -> "Create Table";
            case "VIEW" -> "Create View";
            case "PROCEDURE" -> "Create Procedure";
            case "FUNCTION" -> "Create Function";
            case "TRIGGER" -> "SQL Original Statement";
            default -> "Create Event";
        };
        String sql = "SHOW CREATE " + object.type() + " " + quote(object.schema()) + "." + quote(object.name());
        try (var statement = connection.createStatement()) {
            statement.setQueryTimeout(timeout(deadline));
            try (ResultSet rows = statement.executeQuery(sql)) {
                String ddl = rows.next() ? rows.getString(column) : null;
                return ddl == null
                    ? object.withDdl(null, "DDL unavailable: the connection user may not read this definition")
                    : object.withDdl(ddl, null);
            }
        } catch (SQLException e) {
            if (JdbcFailures.isConnectionFailure(e)) {
                throw e;
            }
            return object.withDdl(null, "DDL unavailable: " + e.getMessage());
        }
    }

    /** Schemas the service may search: schema-wide entries plus the schemas of scoped tables. */
    private static Set<String> searchableSchemas(List<McpServiceDataScope> scopeItems, String dataSourceId) {
        Set<String> schemas = new LinkedHashSet<>(McpDataScopeSchemas.allowedSchemas(scopeItems, dataSourceId));
        for (TableRef table : McpScopeResolution.frozenTableRefs(scopeItems, dataSourceId)) {
            if (table.schema() == null) {
                continue;
            }
            String frozenSchema = table.schema().trim();
            if (!frozenSchema.isEmpty()) {
                schemas.add(frozenSchema);
            }
        }
        return schemas;
    }

    private static ToolExecuteException schemaOutsideScope(String schema) {
        return new ToolExecuteException(ToolError.SCOPE_VIOLATION,
            "Schema " + schema + " is not in this service's data scope");
    }

    private static boolean inScope(List<McpServiceDataScope> scopeItems, String dataSourceId, DbObject object) {
        return McpScopeResolution.tableAllowed(scopeItems, dataSourceId, object.schema(), object.name(), null);
    }

    private static boolean triggerInScope(List<McpServiceDataScope> scopeItems, String dataSourceId, DbObject object) {
        return McpScopeResolution.tableAllowed(scopeItems, dataSourceId, object.schema(), object.table(), null);
    }

    /** Seconds the next statement may run: the tool limit, or less when the call deadline is closer. */
    private static int timeout(Long deadline) {
        return ParameterizedSqlExecutor.queryTimeout(TIMEOUT_SECONDS, deadline);
    }

    private static void rejectSystemSchema(String schema) {
        if (SYSTEM_SCHEMAS.contains(schema.toLowerCase(Locale.ROOT))) {
            throw new ToolExecuteException(ToolError.SCOPE_VIOLATION,
                "System schema " + schema + " is never searchable");
        }
    }

    /** A LIKE pattern matching the text anywhere, with ! escaping the wildcards so they match literally. */
    private static String likePattern(String text) {
        String value = text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
        return "%" + value.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }

    private static String routineKey(String name, String type) {
        return name.toLowerCase(Locale.ROOT) + "\0" + type;
    }

    private static String quote(String identifier) {
        return "`" + identifier.replace("`", "``") + "`";
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
