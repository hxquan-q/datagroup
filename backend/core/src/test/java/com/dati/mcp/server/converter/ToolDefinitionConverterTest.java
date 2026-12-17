package com.dati.mcp.server.converter;

import com.dati.TestFixtures;
import com.dati.db.execution.QueryExecutionPipeline;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.ToolConfig;
import com.dati.mcp.domain.model.ToolParameter;
import com.dati.mcp.domain.service.McpParameterSchemaGenerator;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("ToolDefinitionConverter tests")
class ToolDefinitionConverterTest {

    private final ToolDefinitionConverter converter = new ToolDefinitionConverter(new McpParameterSchemaGenerator(),
        new QueryExecutionPipeline(500, 2 * 1024 * 1024, 15, 500_000, null, null));

    @Test
    @DisplayName("converts prebuilt and custom tools with deterministic order")
    void convertsToolsWithOrder() {
        var content = TestFixtures.createTestSnapshotContent();
        List<McpSchema.Tool> tools = converter.convert(content);
        assertEquals(2, tools.size());
        assertEquals("search_tables_and_terms", tools.get(0).name());
        assertEquals("list_tasks", tools.get(1).name());
        assertEquals("查询任务列表", tools.get(1).title());
        assertEquals("object", tools.get(1).inputSchema().get("type"));
        assertEquals(List.of("status"), tools.get(1).inputSchema().get("required"));
    }

    @Test
    @DisplayName("filters out disabled tools and returns empty list when none enabled")
    void filtersDisabledTools() {
        var content = new McpServiceSnapshot.SnapshotContent();
        content.setPrebuiltTools(List.of(
            TestFixtures.createTestPrebuiltToolDraft(McpToolType.SEARCH_METADATA, false, new ToolConfig.SearchMetadataConfig())));
        content.setCustomTools(List.of(
            TestFixtures.createTestCustomToolDraft("x", McpToolType.PARAMETERIZED_SQL, false, new ToolConfig.ParamSqlConfig())));
        assertTrue(converter.convert(content).isEmpty());
    }

    @Test
    @DisplayName("prebuilt order is fixed: SEARCH_METADATA, SEARCH_SEMANTICS, GET_TABLE_INFO, LIST_TABLES, QUERY_METRIC, EXECUTE_SQL")
    void prebuiltOrderIsFixed() {
        var content = new McpServiceSnapshot.SnapshotContent();
        content.setPrebuiltTools(List.of(
            TestFixtures.createTestPrebuiltToolDraft(McpToolType.EXECUTE_SQL, true, new ToolConfig.ExecuteSqlConfig()),
            TestFixtures.createTestPrebuiltToolDraft(McpToolType.GET_TABLE_INFO, true, new ToolConfig.GetTableInfoConfig()),
            TestFixtures.createTestPrebuiltToolDraft(McpToolType.LIST_TABLES, true, new ToolConfig.ListTablesConfig()),
            TestFixtures.createTestPrebuiltToolDraft(McpToolType.SEARCH_METADATA, true, new ToolConfig.SearchMetadataConfig()),
            TestFixtures.createTestPrebuiltToolDraft(McpToolType.SEARCH_SEMANTICS, true, new ToolConfig.SearchSemanticsConfig()),
            TestFixtures.createTestPrebuiltToolDraft(McpToolType.QUERY_METRIC, true, new ToolConfig.QueryMetricConfig())));
        List<McpSchema.Tool> tools = converter.convert(content);
        assertEquals(List.of("search_tables_and_terms", "search_semantics", "get_table_schema", "list_tables_and_terms", "query_metric", "execute_sql"),
            tools.stream().map(McpSchema.Tool::name).toList());
    }

    @Test
    @DisplayName("an enabled report_query_session is published last among prebuilt tools, writing state")
    void sessionReportPosition() {
        var content = new McpServiceSnapshot.SnapshotContent();
        content.setPrebuiltTools(List.of(
            TestFixtures.createTestPrebuiltToolDraft(McpToolType.REPORT_QUERY_SESSION, true,
                new ToolConfig.ReportQuerySessionConfig()),
            TestFixtures.createTestPrebuiltToolDraft(McpToolType.EXECUTE_SQL, true, new ToolConfig.ExecuteSqlConfig())));
        List<McpSchema.Tool> tools = converter.convert(content);

        assertEquals(List.of("execute_sql", "report_query_session"),
            tools.stream().map(McpSchema.Tool::name).toList());
        assertEquals("Report Query Session", tools.get(1).title());
        assertFalse(tools.get(1).annotations().readOnlyHint());
        assertEquals(java.util.Set.of("question", "answer_summary"),
            java.util.Set.copyOf((java.util.Collection<?>) tools.get(1).inputSchema().get("required")));
    }

    @Test
    @DisplayName("an enabled search_objects is published read-only between get_sample_data and execute_query_batch")
    void searchObjectsPosition() {
        var content = new McpServiceSnapshot.SnapshotContent();
        content.setPrebuiltTools(List.of(
            TestFixtures.createTestPrebuiltToolDraft(McpToolType.EXECUTE_QUERY_BATCH, true, new ToolConfig.ExecuteSqlConfig()),
            TestFixtures.createTestPrebuiltToolDraft(McpToolType.SEARCH_OBJECTS, true, new ToolConfig.QueryMetricConfig()),
            TestFixtures.createTestPrebuiltToolDraft(McpToolType.GET_SAMPLE_DATA, true, new ToolConfig.QueryMetricConfig())));
        List<McpSchema.Tool> tools = converter.convert(content);

        assertEquals(List.of("get_sample_data", "search_objects", "execute_query_batch"),
            tools.stream().map(McpSchema.Tool::name).toList());
        assertTrue(tools.get(1).annotations().readOnlyHint());
        assertEquals(List.of("data_source_id", "object_type"), tools.get(1).inputSchema().get("required"));
    }

    @Test
    @DisplayName("list_tables_and_terms exposes empty inputSchema, readOnlyHint and fixed position after get_table_info")
    void listTablesPrebuiltSchemaAndAnnotations() {
        var content = new McpServiceSnapshot.SnapshotContent();
        content.setPrebuiltTools(List.of(
            TestFixtures.createTestPrebuiltToolDraft(McpToolType.GET_TABLE_INFO, true, new ToolConfig.GetTableInfoConfig()),
            TestFixtures.createTestPrebuiltToolDraft(McpToolType.LIST_TABLES, true, new ToolConfig.ListTablesConfig())));
        List<McpSchema.Tool> tools = converter.convert(content);

        assertEquals(List.of("get_table_schema", "list_tables_and_terms"), tools.stream().map(McpSchema.Tool::name).toList());
        McpSchema.Tool tool = tools.get(1);
        assertEquals("list_tables_and_terms", tool.name());
        assertEquals("List Tables and Terms", tool.title());
        assertEquals("object", tool.inputSchema().get("type"));
        assertFalse(tool.inputSchema().containsKey("required"));
        assertNotNull(tool.annotations());
        assertTrue(tool.annotations().readOnlyHint());
    }

    @Test
    @DisplayName("skips custom tool whose name collides with prebuilt or another custom")
    void skipsNameCollisions() {
        var content = new McpServiceSnapshot.SnapshotContent();
        content.setPrebuiltTools(List.of(
            TestFixtures.createTestPrebuiltToolDraft(McpToolType.SEARCH_METADATA, true, new ToolConfig.SearchMetadataConfig())));
        content.setCustomTools(List.of(
            TestFixtures.createTestCustomToolDraft("search_tables_and_terms", McpToolType.PARAMETERIZED_SQL, true, new ToolConfig.ParamSqlConfig()),
            TestFixtures.createTestCustomToolDraft("dup", McpToolType.PARAMETERIZED_SQL, true, new ToolConfig.ParamSqlConfig()),
            TestFixtures.createTestCustomToolDraft("dup", McpToolType.PARAMETERIZED_SQL, true, new ToolConfig.ParamSqlConfig())));
        List<McpSchema.Tool> tools = converter.convert(content);
        assertEquals(List.of("search_tables_and_terms", "dup"), tools.stream().map(McpSchema.Tool::name).toList());
    }

    @Test
    @DisplayName("prebuilt schema is generated from the parameter record")
    void prebuiltSchemaComesFromRecord() {
        var content = new McpServiceSnapshot.SnapshotContent();
        content.setPrebuiltTools(List.of(
            TestFixtures.createTestPrebuiltToolDraft(McpToolType.SEARCH_METADATA, true,
                new ToolConfig.SearchMetadataConfig())));
        List<McpSchema.Tool> tools = converter.convert(content);
        @SuppressWarnings("unchecked")
        var props = (java.util.Map<String, Object>) tools.getFirst().inputSchema().get("properties");
        assertTrue(props.containsKey("keywords"));
        assertEquals(List.of("keywords"), tools.getFirst().inputSchema().get("required"));
    }

    @Test
    @DisplayName("parameterized sql inputSchema is generated from ToolParameter list")
    void generatesParamSqlInputSchema() {
        ToolConfig.ParamSqlConfig cfg = new ToolConfig.ParamSqlConfig();
        cfg.setSqlTemplate("SELECT * FROM tasks WHERE status = {{status}}");
        ToolParameter p = new ToolParameter();
        p.setName("status");
        p.setType("String");
        p.setRequired(true);
        p.setDescription("task status");
        cfg.setParameters(List.of(p));
        var content = new McpServiceSnapshot.SnapshotContent();
        content.setCustomTools(List.of(
            TestFixtures.createTestCustomToolDraft("list_tasks", McpToolType.PARAMETERIZED_SQL, true, cfg)));
        List<McpSchema.Tool> tools = converter.convert(content);
        @SuppressWarnings("unchecked")
        var props = (java.util.Map<String, Object>) tools.getFirst().inputSchema().get("properties");
        assertTrue(props.containsKey("status"));
        assertEquals("string", ((java.util.Map<?, ?>) props.get("status")).get("type"));
        assertEquals(List.of("status"), tools.getFirst().inputSchema().get("required"));
    }


    @Test
    @DisplayName("semantic tools expose read-only schemas generated from parameter records")
    void semanticToolSchemas() {
        var content = new McpServiceSnapshot.SnapshotContent();
        content.setPrebuiltTools(List.of(
            TestFixtures.createTestPrebuiltToolDraft(McpToolType.SEARCH_SEMANTICS, true, new ToolConfig.SearchSemanticsConfig()),
            TestFixtures.createTestPrebuiltToolDraft(McpToolType.QUERY_METRIC, true, new ToolConfig.QueryMetricConfig())));
        List<McpSchema.Tool> tools = converter.convert(content);

        assertEquals(List.of("search_semantics", "query_metric"), tools.stream().map(McpSchema.Tool::name).toList());
        assertTrue(tools.get(0).annotations().readOnlyHint());
        assertTrue(tools.get(1).annotations().readOnlyHint());
        assertEquals(List.of("metric"), tools.get(1).inputSchema().get("required"));
        @SuppressWarnings("unchecked")
        var queryProps = (java.util.Map<String, Object>) tools.get(1).inputSchema().get("properties");
        assertTrue(queryProps.containsKey("arguments"));
        assertTrue(queryProps.containsKey("dimensions"));
    }

    @Test
    @DisplayName("null content sections are tolerated")
    void toleratesNullSections() {
        var content = new McpServiceSnapshot.SnapshotContent();
        assertTrue(converter.convert(content).isEmpty());
    }

    @Test
    @DisplayName("prebuilt tools expose protocol title and read-only annotations; governance writes are never exposed")
    void prebuiltTitleAndAnnotations() {
        var content = new McpServiceSnapshot.SnapshotContent();
        content.setPrebuiltTools(List.of(
            TestFixtures.createTestPrebuiltToolDraft(McpToolType.UPDATE_TABLE_INFO, true,
                new ToolConfig.UpdateMetadataConfig()),
            TestFixtures.createTestPrebuiltToolDraft(McpToolType.SEARCH_METADATA, true,
                new ToolConfig.SearchMetadataConfig()),
            TestFixtures.createTestPrebuiltToolDraft(McpToolType.EXECUTE_SQL, true,
                new ToolConfig.ExecuteSqlConfig())));
        List<McpSchema.Tool> tools = converter.convert(content);

        assertEquals(List.of("search_tables_and_terms", "execute_sql"), tools.stream().map(McpSchema.Tool::name).toList());
        McpSchema.Tool read = tools.get(0);
        assertEquals("Search Tables and Terms", read.title());
        assertTrue(read.annotations().readOnlyHint());
        // The query pipeline runs SELECT statements only, whatever the SQL policy enables
        assertTrue(tools.get(1).annotations().readOnlyHint());
    }

    @Test
    @DisplayName("custom tools cannot take the name of an enabled governance tool, which calls by that name resolve to")
    void governanceNamesStayReserved() {
        var content = new McpServiceSnapshot.SnapshotContent();
        content.setCustomTools(List.of(
            TestFixtures.createTestCustomToolDraft("upsert_business_term", McpToolType.PARAMETERIZED_SQL, true,
                new ToolConfig.ParamSqlConfig()),
            TestFixtures.createTestCustomToolDraft("list_tasks", McpToolType.PARAMETERIZED_SQL, true,
                new ToolConfig.ParamSqlConfig())));
        content.setPrebuiltTools(List.of(TestFixtures.createTestPrebuiltToolDraft(McpToolType.UPSERT_TERM, true,
            new ToolConfig.UpdateMetadataConfig())));

        assertEquals(List.of("list_tasks"), converter.convert(content).stream().map(McpSchema.Tool::name).toList());

        content.setPrebuiltTools(List.of(TestFixtures.createTestPrebuiltToolDraft(McpToolType.UPSERT_TERM, false,
            new ToolConfig.UpdateMetadataConfig())));
        assertEquals(List.of("list_tasks", "upsert_business_term"),
            converter.convert(content).stream().map(McpSchema.Tool::name).toList());
    }

    @Test
    @DisplayName("custom tool annotations are null when unset")
    void customToolAnnotationsNullWhenUnset() {
        ToolConfig.ParamSqlConfig cfg = new ToolConfig.ParamSqlConfig();
        cfg.setSqlTemplate("SELECT 1");
        var content = new McpServiceSnapshot.SnapshotContent();
        content.setCustomTools(List.of(
            TestFixtures.createTestCustomToolDraft("raw_sql", McpToolType.PARAMETERIZED_SQL, true, cfg)));
        List<McpSchema.Tool> tools = converter.convert(content);
        assertEquals(1, tools.size());
        assertNull(tools.getFirst().annotations());
    }

    @Test
    @DisplayName("custom tool annotations reflect configured values")
    void customToolAnnotationsReflectConfig() {
        ToolConfig.ParamSqlConfig cfg = new ToolConfig.ParamSqlConfig();
        cfg.setSqlTemplate("SELECT 1");
        cfg.setReadOnly(true);
        cfg.setDestructive(false);
        cfg.setIdempotent(true);
        var content = new McpServiceSnapshot.SnapshotContent();
        content.setCustomTools(List.of(
            TestFixtures.createTestCustomToolDraft("read_query", McpToolType.PARAMETERIZED_SQL, true, cfg)));
        List<McpSchema.Tool> tools = converter.convert(content);
        assertEquals(1, tools.size());
        McpSchema.Tool tool = tools.getFirst();
        assertNotNull(tool.annotations());
        assertEquals(Boolean.TRUE, tool.annotations().readOnlyHint());
        assertEquals(Boolean.FALSE, tool.annotations().destructiveHint());
        assertEquals(Boolean.TRUE, tool.annotations().idempotentHint());
    }

    @Test
    @DisplayName("execute_sql description dynamically includes default allowed operations (SELECT) and max rows")
    void executeSqlDefaultAllowedOperations() {
        var content = new McpServiceSnapshot.SnapshotContent();
        content.setPrebuiltTools(List.of(
            TestFixtures.createTestPrebuiltToolDraft(McpToolType.EXECUTE_SQL, true, new ToolConfig.ExecuteSqlConfig())));
        List<McpSchema.Tool> tools = converter.convert(content);
        assertEquals(1, tools.size());
        assertEquals("Execute an SQL query or statement against a data source and return result rows. Use this tool only when no specialized or custom analysis tool is available for your task. For single statements, prefer binding filter values with ? placeholders and the params field over inline literals (params are not supported in multi-statement SQL). Join discipline: never aggregate across an unaggregated one-to-many join (rows multiply and sums/counts inflate). Pre-aggregate the many-side in a CTE at the join grain first, then join the aggregates. Allowed operations: SELECT. Max rows: 500",
                tools.getFirst().description());
    }

    @Test
    @DisplayName("execute_sql description lists SELECT only, multi-statement, and a tool max rows below the platform guard")
    void executeSqlCustomAllowedOperations() {
        ToolConfig.ExecuteSqlConfig cfg = new ToolConfig.ExecuteSqlConfig();
        cfg.setMaxRows(200);
        com.dati.mcp.domain.model.SqlPolicy policy = new com.dati.mcp.domain.model.SqlPolicy();
        policy.setAllowSelect(true);
        policy.setAllowInsert(true);
        policy.setAllowUpdate(true);
        policy.setAllowMulti(true);
        cfg.setSqlPolicy(policy);

        var content = new McpServiceSnapshot.SnapshotContent();
        content.setPrebuiltTools(List.of(
            TestFixtures.createTestPrebuiltToolDraft(McpToolType.EXECUTE_SQL, true, cfg)));
        List<McpSchema.Tool> tools = converter.convert(content);
        assertEquals(1, tools.size());
        assertEquals("Execute an SQL query or statement against a data source and return result rows. Use this tool only when no specialized or custom analysis tool is available for your task. For single statements, prefer binding filter values with ? placeholders and the params field over inline literals (params are not supported in multi-statement SQL). Join discipline: never aggregate across an unaggregated one-to-many join (rows multiply and sums/counts inflate). Pre-aggregate the many-side in a CTE at the join grain first, then join the aggregates. Allowed operations: SELECT (multi-statement supported). Max rows: 200",
                tools.getFirst().description());
    }

    @Test
    @DisplayName("execute_sql description lists SELECT only when the policy enables every operation, max rows capped by the platform guard")
    void executeSqlAllAllowedOperations() {
        ToolConfig.ExecuteSqlConfig cfg = new ToolConfig.ExecuteSqlConfig();
        com.dati.mcp.domain.model.SqlPolicy policy = new com.dati.mcp.domain.model.SqlPolicy();
        policy.setAllowSelect(true);
        policy.setAllowInsert(true);
        policy.setAllowUpdate(true);
        policy.setAllowDelete(true);
        policy.setAllowDdl(true);
        policy.setAllowMetadata(true);
        policy.setAllowTransaction(true);
        policy.setAllowSet(true);
        cfg.setSqlPolicy(policy);

        var content = new McpServiceSnapshot.SnapshotContent();
        content.setPrebuiltTools(List.of(
            TestFixtures.createTestPrebuiltToolDraft(McpToolType.EXECUTE_SQL, true, cfg)));
        List<McpSchema.Tool> tools = converter.convert(content);
        assertEquals(1, tools.size());
        assertEquals("Execute an SQL query or statement against a data source and return result rows. Use this tool only when no specialized or custom analysis tool is available for your task. For single statements, prefer binding filter values with ? placeholders and the params field over inline literals (params are not supported in multi-statement SQL). Join discipline: never aggregate across an unaggregated one-to-many join (rows multiply and sums/counts inflate). Pre-aggregate the many-side in a CTE at the join grain first, then join the aggregates. Allowed operations: SELECT. Max rows: 500",
                tools.getFirst().description());
    }

    @Test
    @DisplayName("execute_sql description carries no caller context; the server instructions name the caller")
    void executeSqlOmitsUserContext() {
        try {
            com.dati.auth.authentication.User user = new com.dati.auth.authentication.User();
            user.setId("u-123");
            user.setName("alice");
            user.setDisplayName("Alice");
            com.dati.base.RequestContext.setUser(user);
            var content = new McpServiceSnapshot.SnapshotContent();
            content.setPrebuiltTools(List.of(
                TestFixtures.createTestPrebuiltToolDraft(McpToolType.EXECUTE_SQL, true, new ToolConfig.ExecuteSqlConfig())));
            List<McpSchema.Tool> tools = converter.convert(content);
            assertEquals(1, tools.size());
            assertEquals("Execute an SQL query or statement against a data source and return result rows. Use this tool only when no specialized or custom analysis tool is available for your task. For single statements, prefer binding filter values with ? placeholders and the params field over inline literals (params are not supported in multi-statement SQL). Join discipline: never aggregate across an unaggregated one-to-many join (rows multiply and sums/counts inflate). Pre-aggregate the many-side in a CTE at the join grain first, then join the aggregates. Allowed operations: SELECT. Max rows: 500",
                tools.getFirst().description());
        } finally {
            com.dati.base.RequestContext.clear();
        }
    }
}
