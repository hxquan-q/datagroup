package com.dati.mcp.domain.model;

import com.dati.base.exception.ErrorMessages;
import lombok.Getter;

public enum ToolError {
    TOOL_NOT_FOUND        ("PARAM_ERROR",       "Tool not found"),
    TOOL_DISABLED         ("PARAM_ERROR",       "Tool is disabled"),
    PARAM_MISSING         ("PARAM_ERROR",       "Missing required parameter: {0}"),
    PARAM_INVALID         ("PARAM_ERROR",       "Invalid parameter: {0}"),
    ENTITY_NOT_FOUND       ("PARAM_ERROR",       "Table/column/term not found: {0}"),
    DATA_SOURCE_NOT_FOUND ("PARAM_ERROR",       "Data source not found: {0}"),
    DATA_SOURCE_UNAVAILABLE ("DATA_SOURCE_UNAVAILABLE",
        "The data source is unavailable. Ask the data source owner to check its availability and connection settings, then retry the same request."),
    // Scope errors carry the complete, resource-specific message supplied by the caller.
    SCOPE_VIOLATION       ("SCOPE_ERROR",       "{0}"),
    SQL_POLICY_VIOLATION  ("PERMISSION_DENIED", "SQL operation not allowed by policy: {0}"),
    ROW_PERMISSION_DENIED ("PERMISSION_DENIED", "Access denied: no permitted values for dimension {0}"),
    ROW_POLICY_WRITE_UNSUPPORTED ("PERMISSION_DENIED", "Write to row-protected table is not allowed: {0}"),
    ROW_POLICY_ENFORCEMENT_FAILED ("PERMISSION_DENIED", "Row-level policy could not be applied: {0}"),
    USER_IDENTITY_REQUIRED ("PERMISSION_DENIED",
        "{0} is restricted per user and cannot be used with a service key, which identifies no user"),
    PERMISSION_DENIED     ("PERMISSION_DENIED", "No permission to access this resource"),
    SQL_EXECUTION_ERROR   ("SQL_ERROR",         "SQL execution failed: {0}"),
    TIME_ZONE_UNAVAILABLE ("TIME_ZONE_UNAVAILABLE", "[TIME_ZONE_UNAVAILABLE] MySQL cannot resolve metric time zone {0}; ask a database administrator to load the MySQL time zone tables or configure a supported fixed offset"),
    SCAN_LIMIT_EXCEEDED   ("SQL_ERROR",         "{0}"),
    JOIN_REPEATS_VALUES   ("SQL_ERROR",
        "{0} counts values more than once: one row of {1} matches many rows of {2} through {3}. "
            + "Pre-aggregate {2} to the join key in a CTE first, then join that result."),
    TABLE_SCHEMA_REQUIRED ("PARAM_ERROR",
        "Call get_table_schema for these tables in this turn before querying them: {0}"),
    COLUMN_UNRESOLVED     ("PARAM_ERROR",
        "Column {0} does not match the published table metadata. Use columns returned by get_table_schema, "
            + "qualify them with a distinct table alias, and give computed columns an alias."),
    SENSITIVE_COLUMN      ("PERMISSION_DENIED",
        "Ad hoc SQL cannot read sensitive columns, whether selected, filtered on or matched by a wildcard: {0}"),
    // Never names the restricted objects: the caller may not be allowed to know them.
    USER_RESTRICTED_DATA  ("PERMISSION_DENIED",
        "This query reads data that is restricted per user, which ad hoc SQL cannot enforce. Use a published metric instead.");
    // TIMEOUT 预留，待超时检测功能实现后加入

    @Getter
    private final String category;
    private final String template;

    ToolError(String category, String template) {
        this.category = category;
        this.template = template;
    }

    public String format(Object... args) {
        return ErrorMessages.format(template, args);
    }
}
