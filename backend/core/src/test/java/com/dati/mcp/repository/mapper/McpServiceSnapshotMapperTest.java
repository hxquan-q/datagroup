package com.dati.mcp.repository.mapper;

import com.dati.TestFixtures;
import com.dati.mcp.domain.model.McpDataScopeAccessMode;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.ToolConfig;
import com.dati.mcp.repository.po.McpServiceSnapshotPO;
import com.dati.semantic.domain.model.OntologyGraph;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("McpServiceSnapshotMapper snapshot content format tests")
class McpServiceSnapshotMapperTest {

    @Test
    void storedRelationsWithoutPhysicalEvidenceOnlySupportDirectJoins() {
        var po = new McpServiceSnapshotPO();
        po.setSnapshotContent("""
            {"relations":[
              {"subject_id":"s","fact_table_id":"a","fact_data_source_id":"ds","fact_schema":"db",
               "fact_table_name":"sales","fact_column":"product_id","dimension_table_id":"b",
               "dimension_data_source_id":"ds","dimension_schema":"db","dimension_table_name":"product",
               "dimension_column":"id","cardinality":"MANY_TO_ONE","owner":"owner","revision":1},
              {"subject_id":"s","fact_table_id":"b","fact_data_source_id":"ds","fact_schema":"db",
               "fact_table_name":"product","fact_column":"category_id","dimension_table_id":"c",
               "dimension_data_source_id":"ds","dimension_schema":"db","dimension_table_name":"category",
               "dimension_column":"id","cardinality":"MANY_TO_ONE","owner":"owner","revision":1}]}
            """);
        var rows = McpServiceSnapshotMapper.toModel(po).getContent().getRelations();
        assertThat(rows).hasSize(2).allSatisfy(row -> {
            assertThat(row.tableRelationId()).isNull();
            assertThat(row.factKeyUnique()).isFalse();
            assertThat(row.dimensionKeyUnique()).isFalse();
        });
        var metric = new McpServiceSnapshot.MetricDraft("m", "s", "ds", "sales", "Sales", null, List.of(),
            null, null, null, null, List.of("product", "category"), List.of(
                new com.dati.semantic.domain.model.MetricDimension("product", "db", "product", "label", null),
                new com.dati.semantic.domain.model.MetricDimension("category", "db", "category", "label", null)),
            "SUM(f.amount)", "db", "sales", null, List.of(), 30, 100, 1);
        var plan = com.dati.mcp.domain.service.InspectMetricExecutor.inspectJoins(metric, rows, OntologyGraph.EMPTY, List.of());
        assertThat(plan.joinPaths()).hasSize(1);
        assertThat(plan.joinRejections()).singleElement().satisfies(r -> assertThat(r.dimension()).isEqualTo("category"));
    }

    @Test
    void freezesConceptsAndMetricTagsInThePublishedJson() {
        var graph = new OntologyGraph(
            List.of(new OntologyGraph.Node("subject", "station", "station", "Station", "A production station",
                List.of(), "table", "id", null)),
            List.of(), List.of(new OntologyGraph.MetricTag("subject", "yield", "station")));
        var snapshot = new McpServiceSnapshot();
        snapshot.setContent(sampleContent());
        snapshot.getContent().setOntology(graph);

        var stored = McpServiceSnapshotMapper.toPO(snapshot);
        assertThat(McpServiceSnapshotMapper.toModel(stored).getContent().getOntology()).isEqualTo(graph);
        assertThat(graph.select(id -> false, 5)).isEqualTo(OntologyGraph.EMPTY);
    }

    private McpServiceSnapshot.SnapshotContent sampleContent() {
        McpServiceSnapshot.SnapshotContent content = new McpServiceSnapshot.SnapshotContent();

        McpServiceSnapshot.ServiceInfo info = new McpServiceSnapshot.ServiceInfo();
        info.setId(TestFixtures.TEST_MCP_SERVICE_ID);
        info.setName("Test MCP Service");
        info.setDescription("desc");
        info.setCode(TestFixtures.TEST_MCP_SERVICE_CODE);
        content.setServiceInfo(info);

        content.setDataScopes(List.of(
                new McpServiceSnapshot.DataScopeDraft(TestFixtures.TEST_MCP_SERVICE_ID,
                        McpDataScopeType.DATA_SOURCE, TestFixtures.TEST_DATASOURCE_ID)));

        ToolConfig.SearchMetadataConfig config = new ToolConfig.SearchMetadataConfig();
        content.setPrebuiltTools(List.of(
                new McpServiceSnapshot.PrebuiltToolDraft(TestFixtures.TEST_MCP_SERVICE_ID,
                        McpToolType.SEARCH_METADATA, true, config)));

        content.setCustomTools(List.of(
                new McpServiceSnapshot.CustomToolDraft(TestFixtures.TEST_MCP_SERVICE_ID,
                        "list_tasks", McpToolType.PARAMETERIZED_SQL, "查询任务列表", "desc",
                        true, TestFixtures.createTestParamSqlConfig())));

        content.setPrompts(List.of(
                new McpServiceSnapshot.PromptDraft(TestFixtures.TEST_MCP_SERVICE_ID,
                        "analyze_table", "desc", true,
                        "SELECT * FROM {{table}}", List.of())));
        return content;
    }

    @Test
    @DisplayName("Snapshot JSON contains business fields only - no id or audit fields")
    void toPO_serializesBusinessFieldsOnly() {
        McpServiceSnapshot snapshot = new McpServiceSnapshot();
        snapshot.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        snapshot.setVersionNumber(1);
        snapshot.setContent(sampleContent());

        String json = McpServiceSnapshotMapper.toPO(snapshot).getSnapshotContent();

        assertThat(json).contains("data_scopes", "prebuilt_tools", "custom_tools", "prompts");
        // 业务字段保留
        assertThat(json).contains(TestFixtures.TEST_DATASOURCE_ID, "list_tasks", "analyze_table");
        // 运行时字段必须不存在：id、service_id 之外的审计字段（created_by/created_at/updated_by/updated_at）
        assertThat(json)
                .doesNotContain("created_by", "created_at", "updated_by", "updated_at");
    }

    @Test
    @DisplayName("Entity ids are not stored in snapshot content")
    void toPO_snapshotJsonHasNoEntityIds() {
        McpServiceSnapshot snapshot = new McpServiceSnapshot();
        snapshot.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        snapshot.setVersionNumber(1);
        snapshot.setContent(sampleContent());

        String json = McpServiceSnapshotMapper.toPO(snapshot).getSnapshotContent();

        // 快照 JSON 中除 service_info.id（= serviceId）外不应出现子实体 id
        assertThat(json).doesNotContain("mcp-ct-001", "mcp-pt-001");
    }

    @Test
    @DisplayName("Legacy snapshot JSON with ids and audit fields still parses (backward compatible)")
    void parseContent_legacyJsonWithRuntimeFields_ignoresUnknown() {
        // 旧格式：data scope/tool/prompt 携带 id 与审计字段（BUG-20260801-001 之前的格式）
        String legacyJson = """
                {
                  "service_info": {"id": "mcp-svc-001", "name": "Test MCP Service", "description": "desc", "code": "test-mcp-service"},
                  "data_scopes": [
                    {"id": "scope-old-1", "service_id": "mcp-svc-001", "scope_type": "DATA_SOURCE", "reference_id": "ds-001",
                     "created_by": "u1", "created_at": "2026-01-01T00:00:00Z", "updated_by": "u1", "updated_at": "2026-01-01T00:00:00Z"}
                  ],
                  "prebuilt_tools": [
                    {"id": "pre-old-1", "service_id": "mcp-svc-001", "tool_type": "SEARCH_METADATA", "enabled": true,
                     "config": {"timeout": 60}, "created_at": "2026-01-01T00:00:00Z"}
                  ],
                  "custom_tools": [
                    {"id": "ct-old-1", "service_id": "mcp-svc-001", "name": "list_tasks", "tool_type": "PARAMETERIZED_SQL",
                     "title": "查询任务列表", "description": "desc", "enabled": true,
                     "config": {"data_source_id": "ds-001", "sql_template": "SELECT 1"}, "created_at": "2026-01-01T00:00:00Z"}
                  ],
                  "prompts": [
                    {"id": "pt-old-1", "service_id": "mcp-svc-001", "name": "analyze_table", "description": "desc", "enabled": true,
                     "content": "SELECT * FROM {{table}}", "parameters": [], "created_at": "2026-01-01T00:00:00Z"}
                  ]
                }
                """;

        McpServiceSnapshotPO po = new McpServiceSnapshotPO();
        po.setSnapshotContent(legacyJson);
        McpServiceSnapshot snapshot = McpServiceSnapshotMapper.toModel(po);

        McpServiceSnapshot.SnapshotContent content = snapshot.getContent();
        assertThat(content).isNotNull();
        assertThat(content.getDataScopes()).hasSize(1);
        assertThat(content.getDataScopes().getFirst().scopeType()).isEqualTo(McpDataScopeType.DATA_SOURCE);
        assertThat(content.getDataScopes().getFirst().referenceId()).isEqualTo("ds-001");
        assertThat(content.getDataScopes().getFirst().accessMode())
                .isEqualTo(McpDataScopeAccessMode.IMPORTED_TABLES);
        assertThat(content.getDataScopes().getFirst().allowedSchemas()).isEmpty();
        assertThat(content.getCustomTools()).hasSize(1);
        assertThat(content.getCustomTools().getFirst().name()).isEqualTo("list_tasks");
        assertThat(content.getCustomTools().getFirst().config()).isInstanceOf(ToolConfig.ParamSqlConfig.class);
        assertThat(content.getPrebuiltTools()).hasSize(1);
        assertThat(content.getPrebuiltTools().getFirst().toolType()).isEqualTo(McpToolType.SEARCH_METADATA);
        assertThat(content.getPrompts()).hasSize(1);
        assertThat(content.getPrompts().getFirst().name()).isEqualTo("analyze_table");
    }

    @Test
    @DisplayName("Data scope access config survives snapshot round-trip")
    void dataScopeAccessConfig_roundTrip() {
        McpServiceDataScope scope = new McpServiceDataScope();
        scope.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        scope.setScopeType(McpDataScopeType.DATA_SOURCE);
        scope.setReferenceId(TestFixtures.TEST_DATASOURCE_ID);
        scope.setAccessMode(McpDataScopeAccessMode.SCHEMA_SCOPE);
        scope.setAllowedSchemas(List.of("sandbox", "public"));

        McpServiceSnapshot.DataScopeDraft draft = McpServiceSnapshotMapper.toDataScopeDraft(scope);
        McpServiceDataScope restored = McpServiceSnapshotMapper.toDataScope(draft);

        assertThat(draft.accessMode()).isEqualTo(McpDataScopeAccessMode.SCHEMA_SCOPE);
        assertThat(draft.allowedSchemas()).containsExactly("sandbox", "public");
        assertThat(restored.getAccessMode()).isEqualTo(McpDataScopeAccessMode.SCHEMA_SCOPE);
        assertThat(restored.getAllowedSchemas()).containsExactly("sandbox", "public");
    }

    @Test
    @DisplayName("Snapshot JSON with access config parses")
    void parseContent_accessConfig() {
        String json = """
                {
                  "data_scopes": [
                    {"service_id": "mcp-svc-001", "scope_type": "DATA_SOURCE", "reference_id": "ds-001",
                     "access_mode": "SCHEMA_SCOPE", "allowed_schemas": ["sandbox"]}
                  ]
                }
                """;

        McpServiceSnapshotPO po = new McpServiceSnapshotPO();
        po.setSnapshotContent(json);
        McpServiceSnapshot snapshot = McpServiceSnapshotMapper.toModel(po);

        McpServiceSnapshot.DataScopeDraft draft = snapshot.getContent().getDataScopes().getFirst();
        assertThat(draft.accessMode()).isEqualTo(McpDataScopeAccessMode.SCHEMA_SCOPE);
        assertThat(draft.allowedSchemas()).containsExactly("sandbox");
    }

    @Test
    @DisplayName("Draft to model mapping rebuilds entities without ids (safe for rollback restore)")
    void toModel_rebuildsEntitiesWithoutIds() {
        McpServiceSnapshot.DataScopeDraft draft = new McpServiceSnapshot.DataScopeDraft(
                TestFixtures.TEST_MCP_SERVICE_ID, McpDataScopeType.DATA_SOURCE, TestFixtures.TEST_DATASOURCE_ID);

        var scope = McpServiceSnapshotMapper.toDataScope(draft);
        assertThat(scope.getId()).isNull();
        assertThat(scope.getServiceId()).isEqualTo(TestFixtures.TEST_MCP_SERVICE_ID);
        assertThat(scope.getScopeType()).isEqualTo(McpDataScopeType.DATA_SOURCE);
        assertThat(scope.getReferenceId()).isEqualTo(TestFixtures.TEST_DATASOURCE_ID);

        McpServiceSnapshot.CustomToolDraft toolDraft = new McpServiceSnapshot.CustomToolDraft(
                TestFixtures.TEST_MCP_SERVICE_ID, "list_tasks", McpToolType.PARAMETERIZED_SQL,
                "查询任务列表", "desc", true, TestFixtures.createTestParamSqlConfig());
        var tool = McpServiceSnapshotMapper.toCustomTool(toolDraft);
        assertThat(tool.getId()).isNull();
        assertThat(tool.getServiceId()).isEqualTo(TestFixtures.TEST_MCP_SERVICE_ID);
        assertThat(tool.getName()).isEqualTo("list_tasks");

        McpServiceSnapshot.PromptDraft promptDraft = new McpServiceSnapshot.PromptDraft(
                TestFixtures.TEST_MCP_SERVICE_ID, "analyze_table", "desc", true,
                "SELECT * FROM {{table}}", List.of());
        var prompt = McpServiceSnapshotMapper.toPrompt(promptDraft);
        assertThat(prompt.getId()).isNull();
        assertThat(prompt.getServiceId()).isEqualTo(TestFixtures.TEST_MCP_SERVICE_ID);
        assertThat(prompt.getName()).isEqualTo("analyze_table");

        McpServiceSnapshot.PrebuiltToolDraft prebuiltDraft = new McpServiceSnapshot.PrebuiltToolDraft(
                TestFixtures.TEST_MCP_SERVICE_ID, McpToolType.SEARCH_METADATA, true, new ToolConfig.SearchMetadataConfig());
        var prebuilt = McpServiceSnapshotMapper.toPrebuiltTool(prebuiltDraft);
        assertThat(prebuilt.getId()).isNull();
        assertThat(prebuilt.getServiceId()).isEqualTo(TestFixtures.TEST_MCP_SERVICE_ID);
        assertThat(prebuilt.getToolType()).isEqualTo(McpToolType.SEARCH_METADATA);
        assertThat(prebuilt.getConfig()).isInstanceOf(ToolConfig.SearchMetadataConfig.class);
    }

    @Test
    @DisplayName("Metrics survive snapshot round-trip and null entries are filtered")
    void metricsRoundTrip() {
        java.util.List<String> aliases = new java.util.ArrayList<>();
        aliases.add("FPY");
        aliases.add(null);
        java.util.List<com.dati.semantic.domain.model.MetricParameter> params = new java.util.ArrayList<>();
        params.add(new com.dati.semantic.domain.model.MetricParameter("start_date", "String", true, null, null));
        params.add(null);
        McpServiceSnapshot.MetricDraft metric = new McpServiceSnapshot.MetricDraft(
            "metric-1", "subject-1", "ds-1", "quality_daily_fpy", "Quality", null,
            aliases, null, null, null, null, List.of("workshop"), "SELECT 1", params, 30, 1000, 3);
        McpServiceSnapshot snapshot = new McpServiceSnapshot();
        snapshot.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        snapshot.setVersionNumber(1);
        McpServiceSnapshot.SnapshotContent content = sampleContent();
        content.setMetrics(List.of(metric));
        snapshot.setContent(content);

        McpServiceSnapshot restored = McpServiceSnapshotMapper.toModel(McpServiceSnapshotMapper.toPO(snapshot));

        assertThat(restored.getContent().getMetrics()).hasSize(1);
        assertThat(restored.getContent().getMetrics().getFirst().code()).isEqualTo("quality_daily_fpy");
        assertThat(restored.getContent().getMetrics().getFirst().aliases()).containsExactly("FPY");
        assertThat(restored.getContent().getMetrics().getFirst().parameters()).hasSize(1);
    }
    @Test
    @DisplayName("Table relations survive snapshot round-trip")
    void tableRelationsRoundTrip() {
        McpServiceSnapshot.TableRelationDraft relation = new McpServiceSnapshot.TableRelationDraft(
            "subject-1", "fact-1", "ds-1", "mes", "t_pass", "FMoID",
            "dim-1", "ds-1", "mes", "t_mo", "F_id", "MANY_TO_ONE", "owner", 2);
        McpServiceSnapshot snapshot = new McpServiceSnapshot();
        snapshot.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        snapshot.setVersionNumber(1);
        McpServiceSnapshot.SnapshotContent content = sampleContent();
        content.setRelations(List.of(relation));
        snapshot.setContent(content);

        McpServiceSnapshot restored = McpServiceSnapshotMapper.toModel(McpServiceSnapshotMapper.toPO(snapshot));

        assertThat(restored.getContent().getRelations()).containsExactly(relation);
    }
}
