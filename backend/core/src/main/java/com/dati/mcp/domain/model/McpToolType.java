package com.dati.mcp.domain.model;

import com.dati.mcp.domain.model.param.ExecuteSqlArgs;
import com.dati.mcp.domain.model.param.ExecuteQueryBatchArgs;
import com.dati.mcp.domain.model.param.GetTableInfoArgs;
import com.dati.mcp.domain.model.param.GetSampleDataArgs;
import com.dati.mcp.domain.model.param.InspectMetricArgs;
import com.dati.mcp.domain.model.param.ListTablesArgs;
import com.dati.mcp.domain.model.param.SearchMetadataArgs;
import com.dati.mcp.domain.model.param.SearchObjectsArgs;
import com.dati.mcp.domain.model.param.SearchSemanticsArgs;
import com.dati.mcp.domain.model.param.QueryMetricArgs;
import com.dati.mcp.domain.model.param.ReportQuerySessionArgs;
import com.dati.mcp.domain.model.param.UpdateColumnInfoArgs;
import com.dati.mcp.domain.model.param.UpdateTableInfoArgs;
import com.dati.mcp.domain.model.param.UpsertTermArgs;
import lombok.Getter;

@Getter
public enum McpToolType {
    SEARCH_METADATA(
        "search_tables_and_terms",
        "Search Tables and Terms",
        "Search published metrics, database tables, column names, sample values, governed table relations, and business terms by keywords. Always use this unified entry first; it returns confirmed join keys and, when query_metric is published, copyable call examples instead of requiring guessed tables or exploratory SQL. Results list metrics and relations first, then tables; each table lists only the columns that matched a keyword, so call get_table_schema for its full column list.",
        SearchMetadataArgs.class,
        "{\"readOnlyHint\":true}",
        true
    ),
    GET_TABLE_INFO(
        "get_table_schema",
        "Get Table Schema",
        "Get detailed column schemas (names, types, comments, and sample values) for specified tables (up to 20 tables), plus governed relation paths touching those tables. Use these confirmed join keys instead of guessing joins.",
        GetTableInfoArgs.class,
        "{\"readOnlyHint\":true}",
        true
    ),
    LIST_TABLES(
        "list_tables_and_terms",
        "List Tables and Terms",
        "List available tables (with schema, name, and description; overview only, no columns), governed table relations, and business terms under the service scope. Use optional keyword and limit parameters to narrow large catalogs instead of fetching every table at once.",
        ListTablesArgs.class,
        "{\"readOnlyHint\":true}",
        true
    ),
    SEARCH_SEMANTICS(
        "search_semantics",
        "Search Semantic Metrics",
        "Search published business metrics and governed table relations by keywords, aliases, or question fragments. Use this before query_metric or SQL planning to discover exact governed metric codes, required parameters, and confirmed join keys. Results are paged with optional limit (default 10, max 50) and offset (default 0); when has_more is true, advance offset to fetch the next page.",
        SearchSemanticsArgs.class,
        "{\"readOnlyHint\":true}",
        true
    ),
    QUERY_METRIC(
        "query_metric",
        "Query Metric",
        "Execute a published governed metric by ID, code, name, or alias. Use search_semantics then inspect_metric. "
            + "MySQL trends support day, ISO week (starts Monday), or month as advertised by the metric. "
            + "Pass an explicit half-open window [start_time, end_time) in arguments when using time_grain. "
            + "In the result, metric.grain describes the metric definition; time_grain is the applied calendar bucket "
            + "or null when the query does not apply one. Use execution.results[].columns for the database's actual column labels. "
            + "When present, applied_defaults lists published optional defaults bound by this query. "
            + "Send required user inputs explicitly even if inspect_metric shows a suggested default.",
        QueryMetricArgs.class,
        "{\"readOnlyHint\":true}",
        true
    ),
    EXECUTE_QUERY_BATCH(
        "execute_query_batch",
        "Execute Query Batch",
        "Run up to 10 ordered read-only SELECT statements in one call. Use for multi-step attribution analysis: each statement is validated and executed independently with the same policy, scope, and execution-plan guardrails as execute_sql; per-step errors do not abort the batch. Prefer binding filter values with ? placeholders over inline literals: params[i] holds the values for statements[i] in order (params are not supported in a multi-statement entry). Join discipline: never aggregate across an unaggregated one-to-many join (rows multiply and sums/counts inflate). Pre-aggregate the many-side in a CTE at the join grain first, then join the aggregates.",
        ExecuteQueryBatchArgs.class,
        "{\"readOnlyHint\":true}",
        true
    ),
    GET_SAMPLE_DATA(
        "get_sample_data",
        "Get Sample Data",
        "Preview a small sample of table rows with sensitive columns masked. Use this to inspect value formats before writing queries instead of running unfiltered SELECTs on large tables.",
        GetSampleDataArgs.class,
        "{\"readOnlyHint\":true}",
        true
    ),
    SEARCH_OBJECTS(
        "search_objects",
        "Search Database Objects",
        "Search the tables, views, stored procedures and functions, triggers, and events of a MySQL data source by name "
            + "or comment, and read their summaries or full CREATE statements (detail_level full_ddl), including stored "
            + "procedure bodies. Use it to read how a report procedure or view computes a figure before reproducing the "
            + "logic in SQL. Only schemas in the service data scope can be searched: schema-wide scope entries and the "
            + "schemas of scoped tables. Tables and views are limited to the scoped tables, and triggers to the scoped "
            + "tables they belong to. Routines and events are visible for every scoped schema, including definitions "
            + "that reference tables outside the scope, because their bodies are not parsed or redacted. System "
            + "schemas are never searched. Results are paged: total counts every match, and offset fetches the next page.",
        SearchObjectsArgs.class,
        "{\"readOnlyHint\":true}",
        false
    ),
    INSPECT_METRIC(
        "inspect_metric",
        "Inspect Metric",
        "Inspect a published governed metric before querying: measure expression, fact table, allowed dimensions with table/column mappings, time field, confirmed join paths, parameters, and a copyable example when query_metric is published. "
            + "For structured metrics, groupable_dimensions lists grouping choices without time buckets. When time_grain is set, bucket_start is reserved. "
            + "Grouping names that differ only by case may be used individually, not together. Use filterable_fields for filters in arguments. "
            + "A default listed for required user input is a suggestion to send explicitly, not a server-filled value.",
        InspectMetricArgs.class,
        "{\"readOnlyHint\":true}",
        true
    ),
    EXECUTE_SQL(
        "execute_sql",
        "Execute SQL",
        "Execute an SQL query or statement against a data source and return result rows. Use this tool only when no specialized or custom analysis tool is available for your task. For single statements, prefer binding filter values with ? placeholders and the params field over inline literals (params are not supported in multi-statement SQL). Join discipline: never aggregate across an unaggregated one-to-many join (rows multiply and sums/counts inflate). Pre-aggregate the many-side in a CTE at the join grain first, then join the aggregates.",
        ExecuteSqlArgs.class,
        "{\"readOnlyHint\":true}",
        true
    ),
    REPORT_QUERY_SESSION(
        "report_query_session",
        "Report Query Session",
        "Record the user's original question, final answer summary, outcome, and any semantic/knowledge gaps after answering or clarifying a data question. Call once at the end of each turn when this tool is available.",
        ReportQuerySessionArgs.class,
        "{\"readOnlyHint\":false,\"destructiveHint\":false,\"idempotentHint\":false,\"openWorldHint\":false}",
        true
    ),
    UPDATE_TABLE_INFO(
        "update_table_metadata",
        "Update Table Metadata",
        "Enrich table description or aliases after analysis to improve future queries and search accuracy.",
        UpdateTableInfoArgs.class,
        "{\"readOnlyHint\":false,\"destructiveHint\":false,\"idempotentHint\":true,\"openWorldHint\":true}",
        false
    ),
    UPDATE_COLUMN_INFO(
        "update_column_metadata",
        "Update Column Metadata",
        "Enrich column descriptions (e.g. business meanings, enum mappings) or aliases after analysis to improve future queries.",
        UpdateColumnInfoArgs.class,
        "{\"readOnlyHint\":false,\"destructiveHint\":false,\"idempotentHint\":true,\"openWorldHint\":true}",
        false
    ),
    UPSERT_TERM(
        "upsert_business_term",
        "Upsert Business Term",
        "Create or update a business glossary term (definition, calculation rules, or aliases) under a subject after analysis.",
        UpsertTermArgs.class,
        "{\"readOnlyHint\":false,\"destructiveHint\":false,\"idempotentHint\":true,\"openWorldHint\":true}",
        false
    ),
    PARAMETERIZED_SQL(
        null,   // no predefined name — user defines it
        null,   // no protocol title
        null,   // user-defined description
        null,   // no record contract — schema generated from ToolParameter list
        null,   // no annotations
        true    // custom tools default enabled; irrelevant for the lazy-init path
    );

    private final String toolName;
    private final String title;
    private final String description;
    private final Class<?> parameterType;
    private final String annotationsJson;
    private final boolean defaultEnabled;

    McpToolType(String name, String title, String description, Class<?> parameterType, String annotationsJson,
                boolean defaultEnabled) {
        this.toolName = name;
        this.title = title;
        this.description = description;
        this.parameterType = parameterType;
        this.annotationsJson = annotationsJson;
        this.defaultEnabled = defaultEnabled;
    }

    public ToolConfig getDefaultConfig() {
        return switch (this) {
            case SEARCH_METADATA -> new ToolConfig.SearchMetadataConfig();
            case GET_TABLE_INFO -> new ToolConfig.GetTableInfoConfig();
            case LIST_TABLES -> new ToolConfig.ListTablesConfig();
            case SEARCH_SEMANTICS -> new ToolConfig.SearchSemanticsConfig();
            case QUERY_METRIC -> new ToolConfig.QueryMetricConfig();
            case INSPECT_METRIC -> new ToolConfig.QueryMetricConfig();
            case GET_SAMPLE_DATA, SEARCH_OBJECTS -> new ToolConfig.QueryMetricConfig();
            case EXECUTE_QUERY_BATCH -> new ToolConfig.ExecuteSqlConfig();
            case EXECUTE_SQL -> new ToolConfig.ExecuteSqlConfig();
            case REPORT_QUERY_SESSION -> new ToolConfig.ReportQuerySessionConfig();
            case UPDATE_TABLE_INFO, UPDATE_COLUMN_INFO, UPSERT_TERM -> new ToolConfig.UpdateMetadataConfig();
            case PARAMETERIZED_SQL -> new ToolConfig.ParamSqlConfig();
        };
    }

    public boolean isPrebuilt() {
        return this != PARAMETERIZED_SQL;
    }

    public boolean returnsMetricCallExamples() {
        return this == INSPECT_METRIC || this == SEARCH_SEMANTICS || this == SEARCH_METADATA;
    }

    public boolean isGovernanceOnly() {
        return this == UPDATE_TABLE_INFO || this == UPDATE_COLUMN_INFO || this == UPSERT_TERM;
    }
}
