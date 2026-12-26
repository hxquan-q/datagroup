package com.dati;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.auth.domain.service.ApiKeyService;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.mapper.UserMapper;
import com.dati.base.PlatformVersion;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.datasource.domain.model.ColumnInfo;
import com.dati.datasource.domain.model.DataSource;
import com.dati.datasource.domain.model.TableInfo;
import com.dati.datasource.domain.service.ColumnService;
import com.dati.datasource.domain.service.ColumnValueService;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.datasource.domain.service.JdbcMetaService;
import com.dati.datasource.domain.service.JdbcMetaService.TableName;
import com.dati.datasource.domain.service.TableService;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.datasource.server.pojo.AddTableRequest;
import com.dati.db.Column;
import com.dati.db.DbType;
import com.dati.db.Table;
import com.dati.mcp.domain.model.McpCustomTool;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpPrompt;
import com.dati.mcp.domain.model.McpService;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.PromptParameter;
import com.dati.mcp.domain.model.ToolConfig;
import com.dati.mcp.domain.model.ToolParameter;
import com.dati.mcp.domain.service.McpPromptService;
import com.dati.mcp.domain.service.McpServiceAccessService;
import com.dati.mcp.domain.service.McpServiceService;
import com.dati.mcp.domain.service.McpToolService;
import com.dati.semantic.domain.SemanticEntityType;
import com.dati.semantic.domain.TermRelationType;
import com.dati.semantic.domain.model.Concept;
import com.dati.semantic.domain.model.ConceptRelation;
import com.dati.semantic.domain.model.Metric;
import com.dati.semantic.domain.model.MetricDimension;
import com.dati.semantic.domain.model.Subject;
import com.dati.semantic.domain.model.TableRelation;
import com.dati.semantic.domain.model.Term;
import com.dati.semantic.domain.model.ValidationCase;
import com.dati.semantic.domain.service.MetricService;
import com.dati.semantic.domain.service.OntologyService;
import com.dati.semantic.domain.service.SubjectService;
import com.dati.semantic.domain.service.TableRelationService;
import com.dati.semantic.domain.service.TermService;
import com.dati.semantic.domain.service.ValidationCaseService;
import com.dati.semantic.search.SemanticSearchDocument;
import com.dati.semantic.search.SemanticSearchEngine;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.MissingNode;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Exporting a data source as a semantic package and importing it back, against the real metadata database. */
@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:semantic-package;MODE=MySQL;DB_CLOSE_DELAY=-1"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
class SemanticPackageHttpTest {
    private static final String SOURCE_URL = "jdbc:mysql://source.example:3306/mes";
    private static final String SOURCE_USER = "source-reader-6b2a";
    private static final String TARGET_URL = "jdbc:mysql://target.example:3306/mes";
    private static final String SOURCE_SECRET = "source-secret-7d1f";

    @MockitoBean private JdbcMetaService remote;
    @MockitoSpyBean private ValidationCaseService validationCases;
    @MockitoSpyBean private SemanticSearchEngine search;
    @Autowired private MockMvc http;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository users;
    @Autowired private ApiKeyService keys;
    @Autowired private DataSourceService dataSources;
    @Autowired private TableService tableService;
    @Autowired private TableInfoDAO tables;
    @Autowired private ColumnInfoDAO columns;
    @Autowired private ColumnService columnService;
    @Autowired private ColumnValueService valueService;
    @Autowired private SubjectService subjects;
    @Autowired private TermService terms;
    @Autowired private TableRelationService relations;
    @Autowired private OntologyService ontology;
    @Autowired private MetricService metrics;
    @Autowired private McpServiceService services;
    @Autowired private McpServiceAccessService access;
    @Autowired private McpToolService tools;
    @Autowired private McpPromptService prompts;

    /** Tables of schema {@code mes} in the fake source and target databases. */
    private final Map<String, List<Column>> catalog = new LinkedHashMap<>();
    /** Created once: every test method runs on a new instance against the same metadata database. */
    private static User owner;
    private static String ownerKey;

    private record Fixture(String dataSourceId, String subjectId, String subjectName, String serviceId, String code) {
    }

    @BeforeEach
    void setUp() throws Exception {
        catalog.clear();
        catalog.put("orders", List.of(new Column("id", "BIGINT", "订单号"), new Column("customer_id", "BIGINT", "客户"),
            new Column("amount", "DECIMAL", "金额"), new Column("status", "VARCHAR", "状态"),
            new Column("created_at", "DATETIME", "下单时间")));
        catalog.put("customers", List.of(new Column("id", "BIGINT", "客户号"), new Column("name", "VARCHAR", "名称"),
            new Column("region", "VARCHAR", "区域")));
        when(remote.resolveCurrentSchema(any(), any())).thenReturn("mes");
        when(remote.getTables(anyString(), anyString())).thenAnswer(call -> "mes".equals(call.getArgument(1))
            ? catalog.keySet().stream().map(name -> new Table(name, name + " table")).toList() : List.of());
        when(remote.getColumns(anyString(), anyString(), anyString())).thenAnswer(call ->
            catalog.getOrDefault(call.<String>getArgument(2), List.of()));
        when(remote.describeTables(any(), any())).thenAnswer(call -> {
            Map<TableName, List<String>> described = new LinkedHashMap<>();
            for (TableName name : call.<Collection<TableName>>getArgument(1)) {
                described.put(name, "mes".equals(name.schema())
                    ? catalog.getOrDefault(name.name(), List.of()).stream().map(Column::name).toList() : List.of());
            }
            return described;
        });
        if (owner == null) {
            owner = user("package-owner", UserRole.ADMIN);
            ownerKey = key(owner.getId());
        }
    }

    @Test
    void exportsWithoutSecretsAndImportsIntoANewDataSourceThatExportsTheSamePackage() throws Exception {
        Fixture source = source("rt");
        String sourceKey = jdbc.queryForObject("select access_key from mcp_service where id = ?", String.class,
            source.serviceId());
        String body = http.perform(get("/v1/data-sources/" + source.dataSourceId() + "/semantic-package")
                .header(HttpHeaders.AUTHORIZATION, ownerKey))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("MES rt-semantic-")))
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(body).doesNotContain(SOURCE_SECRET, sourceKey, "10.0.0.0/8", "access_key", "ip_allowlist",
            "\"password\"", source.dataSourceId(), SOURCE_URL, SOURCE_USER);
        JsonNode exported = JsonUtils.parseJson(body);
        assertThat(exported.path("format").asText()).isEqualTo("xiaoai.semantic-package");
        assertThat(exported.path("version").asInt()).isEqualTo(1);
        assertThat(exported.path("platform_version").asText()).isEqualTo(PlatformVersion.CURRENT);
        assertThat(exported.path("data_source").path("name").asText()).isEqualTo("MES rt");
        assertThat(exported.path("data_source").path("type").asText()).isEqualTo("MYSQL");
        assertThat(exported.path("data_source").has("jdbc_url")).isFalse();
        assertThat(exported.path("data_source").has("username")).isFalse();
        assertThat(exported.path("mcp_services").get(0).path("custom_tools").get(0).path("config")
            .has("data_source_id")).isFalse();

        jdbc.update("update mcp_service set code = ? where id = ?", "sales-rt-origin", source.serviceId());
        JsonNode preview = preview(exported, newTarget("MES copy"));
        assertThat(preview.path("token").asText()).matches("[a-f0-9]{64}");
        assertThat(preview.path("target").path("mode").asText()).isEqualTo("NEW");
        assertThat(preview.path("target").path("data_source_id").isNull()).isTrue();
        assertThat(preview.path("target").path("name").asText()).isEqualTo("MES copy");
        assertThat(keysOf(preview.path("categories"))).containsExactly("tables", "columns", "column_values",
            "subjects", "terms", "relations", "concepts", "concept_relations", "metrics", "validation_cases",
            "mcp_services");
        Map<String, JsonNode> counts = categories(preview);
        assertThat(counts.get("tables").path("created").asInt()).isEqualTo(2);
        assertThat(counts.get("columns").path("created").asInt()).isEqualTo(8);
        assertThat(counts.get("column_values").path("created").asInt()).isEqualTo(2);
        for (String category : List.of("subjects", "terms", "relations", "concept_relations", "metrics",
            "validation_cases", "mcp_services")) {
            assertThat(counts.get(category).path("created").asInt()).as(category).isEqualTo(1);
        }
        assertThat(counts.get("concepts").path("created").asInt()).isEqualTo(2);
        assertThat(preview.path("skipped").isEmpty()).isTrue();
        assertThat(codes(preview.path("warnings"))).containsExactly("MCP_SERVICES_STAY_DRAFT");

        JsonNode applied = apply(exported, newTarget("MES copy"), preview.path("token").asText());
        String copy = applied.path("data_source_id").asText();
        assertThat(copy).isNotBlank().isNotEqualTo(source.dataSourceId());
        assertThat(applied.path("categories").toString()).isEqualTo(preview.path("categories").toString());
        JsonNode service = applied.path("mcp_services").get(0);
        assertThat(service.path("code").asText()).isEqualTo("sales-rt");
        assertThat(service.path("status").asText()).isEqualTo("DRAFT");
        String copiedService = service.path("id").asText();
        assertThat(jdbc.queryForObject("select config from mcp_custom_tool where service_id = ?", String.class,
            copiedService)).contains("\"data_source_id\":\"" + copy + "\"").doesNotContain(source.dataSourceId());
        Map<String, Object> copiedAccess = jdbc.queryForMap(
            "select access_key, ip_allowlist, call_timeout_seconds from mcp_service where id = ?", copiedService);
        assertThat(copiedAccess.get("access_key")).isNotNull().isNotEqualTo(sourceKey);
        assertThat(copiedAccess.get("ip_allowlist")).isNull();
        assertThat(((Number) copiedAccess.get("call_timeout_seconds")).intValue()).isEqualTo(45);
        assertThat(jdbc.queryForObject("select created_by from data_source where id = ?", String.class, copy))
            .isEqualTo(owner.getId());

        JsonNode again = export(copy);
        assertThat(again.path("data_source").path("name").asText()).isEqualTo("MES copy");
        assertThat(again.path("data_source").has("jdbc_url")).isFalse();
        assertThat(again.path("data_source").has("username")).isFalse();
        assertThat(jdbc.queryForObject("select jdbc_url from data_source where id = ?", String.class, copy))
            .isEqualTo(TARGET_URL);
        assertThat(jdbc.queryForObject("select user_name from data_source where id = ?", String.class, copy))
            .isEqualTo("writer");
        assertThat(again.path("tables")).isEqualTo(exported.path("tables"));
        assertThat(again.path("subjects")).isEqualTo(exported.path("subjects"));
        assertThat(again.path("mcp_services")).isEqualTo(exported.path("mcp_services"));
    }

    @Test
    void exportsNoValuesForTablesProtectedByAnEnabledRowPolicy() throws Exception {
        Fixture source = source("policy");
        String regionId = columnId(source.dataSourceId(), "customers", "region");
        String customersId = jdbc.queryForObject("select table_id from column_info where id = ?", String.class,
            regionId);
        signIn();
        try {
            valueService.saveValues(source.dataSourceId(), customersId, regionId,
                List.of(value("EAST", List.of("华东"))), null);
        } finally {
            RequestContext.clear();
        }
        enableRowPolicy(source.dataSourceId(), "mes", "orders");

        JsonNode exported = export(source.dataSourceId());

        assertThat(column(exported, "orders", "status").path("values").isEmpty()).isTrue();
        assertThat(column(exported, "customers", "region").path("values")).hasSize(1);
        assertThat(named(column(exported, "customers", "region").path("values"), "value", "EAST")
            .path("synonyms").get(0).asText()).isEqualTo("华东");
    }

    @Test
    void exportsValuesForTablesWhoseRowPolicyIsDisabled() throws Exception {
        Fixture source = source("policy-off");
        String regionId = columnId(source.dataSourceId(), "customers", "region");
        String customersId = jdbc.queryForObject("select table_id from column_info where id = ?", String.class,
            regionId);
        signIn();
        try {
            valueService.saveValues(source.dataSourceId(), customersId, regionId,
                List.of(value("EAST", List.of("华东"))), null);
        } finally {
            RequestContext.clear();
        }
        insertRowPolicy(source.dataSourceId(), "mes", "orders", false);

        JsonNode exported = export(source.dataSourceId());

        JsonNode values = column(exported, "orders", "status").path("values");
        assertThat(values).hasSize(2);
        assertThat(named(values, "value", "PAID").path("synonyms").get(0).asText()).isEqualTo("已支付");
        JsonNode regionValues = column(exported, "customers", "region").path("values");
        assertThat(regionValues).hasSize(1);
        assertThat(named(regionValues, "value", "EAST").path("synonyms").get(0).asText()).isEqualTo("华东");
    }

    @Test
    void reimportingOntoTheSourceReportsEverythingUnchangedAndWritesNothing() throws Exception {
        Fixture source = source("self");
        JsonNode exported = export(source.dataSourceId());
        List<Map<String, Object>> before = snapshot();

        JsonNode preview = preview(exported, existing(source.dataSourceId()));
        assertThat(preview.path("target").path("data_source_id").asText()).isEqualTo(source.dataSourceId());
        assertThat(preview.path("target").path("name").asText()).isEqualTo("MES self");
        for (JsonNode category : preview.path("categories")) {
            assertThat(category.path("created").asInt() + category.path("updated").asInt()
                + category.path("skipped").asInt()).as(category.toString()).isZero();
            assertThat(category.path("unchanged").asInt()).as(category.toString()).isPositive();
        }
        assertThat(preview.path("skipped").isEmpty()).isTrue();
        assertThat(preview.path("warnings").isEmpty()).isTrue();

        JsonNode applied = apply(exported, existing(source.dataSourceId()), preview.path("token").asText());
        assertThat(applied.path("data_source_id").asText()).isEqualTo(source.dataSourceId());
        assertThat(applied.path("mcp_services").get(0).path("id").asText()).isEqualTo(source.serviceId());
        assertThat(snapshot()).isEqualTo(before);
    }

    @Test
    void importingIntoAnExistingDataSourceUpdatesChangedObjectsAndKeepsTheRest() throws Exception {
        Fixture source = source("upd");
        JsonNode exported = export(source.dataSourceId());
        String statusId = columnId(source.dataSourceId(), "orders", "status");
        signIn();
        try {
            var term = new Term();
            term.setSubjectId(source.subjectId());
            term.setName("目标专用");
            terms.createTerm(term);
            String ordersId = jdbc.queryForObject("select table_id from column_info where id = ?", String.class,
                statusId);
            valueService.saveValues(source.dataSourceId(), ordersId, statusId,
                List.of(value("CLOSED", List.of("已关闭"))), null);
        } finally {
            RequestContext.clear();
        }
        ObjectNode orders = table(exported, "orders");
        orders.put("description", "订单事实表（导入）");
        orders.putArray("aliases").add("order").add("sales order");
        ObjectNode status = column(exported, "orders", "status");
        status.put("description", "订单状态（导入）");
        status.putArray("aliases").add("state").add("order status");
        ObjectNode subject = (ObjectNode) exported.path("subjects").get(0);
        ObjectNode term = (ObjectNode) subject.path("terms").get(0);
        term.put("description", "已支付订单金额（导入）");
        term.putArray("aliases").add("GMV").add("revenue");
        ObjectNode metric = (ObjectNode) subject.path("metrics").get(0);
        metric.put("description", "订单金额合计");
        metric.putArray("aliases").add("amount");

        JsonNode preview = preview(exported, existing(source.dataSourceId()));
        Map<String, JsonNode> counts = categories(preview);
        assertThat(counts.get("tables").path("updated").asInt()).isEqualTo(1);
        assertThat(counts.get("tables").path("unchanged").asInt()).isEqualTo(1);
        assertThat(counts.get("columns").path("updated").asInt()).isEqualTo(1);
        assertThat(counts.get("columns").path("unchanged").asInt()).isEqualTo(7);
        assertThat(counts.get("column_values").path("unchanged").asInt()).isEqualTo(2);
        assertThat(counts.get("subjects").path("unchanged").asInt()).isEqualTo(1);
        assertThat(counts.get("terms").path("updated").asInt()).isEqualTo(1);
        assertThat(counts.get("metrics").path("updated").asInt()).isEqualTo(1);
        assertThat(counts.get("validation_cases").path("unchanged").asInt()).isEqualTo(1);
        assertThat(counts.get("mcp_services").path("unchanged").asInt()).isEqualTo(1);
        assertThat(preview.path("skipped").isEmpty()).isTrue();
        assertThat(preview.path("warnings").isEmpty()).isTrue();

        JsonNode applied = apply(exported, existing(source.dataSourceId()), preview.path("token").asText());
        assertThat(applied.path("categories")).isEqualTo(preview.path("categories"));
        JsonNode again = export(source.dataSourceId());
        assertThat(table(again, "orders").path("description").asText()).isEqualTo("订单事实表（导入）");
        assertThat(table(again, "orders").path("aliases")).isEqualTo(orders.path("aliases"));
        assertThat(column(again, "orders", "status").path("description").asText()).isEqualTo("订单状态（导入）");
        assertThat(column(again, "orders", "status").path("aliases")).isEqualTo(status.path("aliases"));
        JsonNode subjectAgain = again.path("subjects").get(0);
        assertThat(named(subjectAgain.path("terms"), "name", "销售额").path("aliases")).isEqualTo(term.path("aliases"));
        assertThat(subjectAgain.path("metrics").get(0).path("description").asText()).isEqualTo("订单金额合计");
        assertThat(named(subjectAgain.path("terms"), "name", "目标专用").isMissingNode()).isFalse();
        assertThat(jdbc.queryForList("select value_text from column_value where column_id = ? order by value_text",
            String.class, statusId)).containsExactly("CLOSED", "OPEN", "PAID");
    }

    @Test
    void anImportNeverTurnsValueExtractionOffSoCuratedValuesSurvive() throws Exception {
        Fixture source = source("extract");
        JsonNode exported = export(source.dataSourceId());
        String statusId = columnId(source.dataSourceId(), "orders", "status");
        ObjectNode status = column(exported, "orders", "status");
        status.put("extract_value_enabled", false);
        status.putArray("values");
        List<Map<String, Object>> before = snapshot();

        JsonNode unchanged = preview(exported, existing(source.dataSourceId()));
        assertThat(categories(unchanged).get("columns").path("updated").asInt()).isZero();
        assertThat(categories(unchanged).get("columns").path("unchanged").asInt()).isEqualTo(8);
        apply(exported, existing(source.dataSourceId()), unchanged.path("token").asText());
        assertThat(snapshot()).isEqualTo(before);

        status.put("description", "订单状态（导入）");
        JsonNode updated = preview(exported, existing(source.dataSourceId()));
        assertThat(categories(updated).get("columns").path("updated").asInt()).isEqualTo(1);
        apply(exported, existing(source.dataSourceId()), updated.path("token").asText());
        Map<String, Object> column = jdbc.queryForMap(
            "select extract_value_enabled, description from column_info where id = ?", statusId);
        assertThat(column.get("extract_value_enabled")).isEqualTo(true);
        assertThat(column.get("description")).isEqualTo("订单状态（导入）");
        assertThat(jdbc.queryForList("select value_text from column_value where column_id = ? order by value_text",
            String.class, statusId)).containsExactly("OPEN", "PAID");
        assertThat(jdbc.queryForObject("select synonyms from column_value where column_id = ? and value_text = 'PAID'",
            String.class, statusId)).contains("已支付");
    }

    @Test
    void fieldsThePackageLeavesEmptyKeepTheirTargetValueAndCountAsUnchanged() throws Exception {
        Fixture source = source("keep");
        JsonNode exported = export(source.dataSourceId());
        table(exported, "orders").putNull("max_range_days");
        ObjectNode subject = (ObjectNode) exported.path("subjects").get(0);
        ((ObjectNode) subject.path("relations").get(0)).putNull("cardinality");
        ((ObjectNode) subject.path("metrics").get(0)).putNull("timeout").putNull("max_rows");
        ((ObjectNode) subject.path("validation_cases").get(0)).putNull("question");
        ObjectNode service = (ObjectNode) exported.path("mcp_services").get(0);
        ((ObjectNode) service.path("custom_tools").get(0)).putNull("description");
        ((ObjectNode) service.path("prompts").get(0)).putNull("content");
        List<Map<String, Object>> before = snapshot();

        JsonNode preview = preview(exported, existing(source.dataSourceId()));
        for (JsonNode category : preview.path("categories")) {
            assertThat(category.path("created").asInt() + category.path("updated").asInt()
                + category.path("skipped").asInt()).as(category.toString()).isZero();
        }
        assertThat(preview.path("warnings").isEmpty()).isTrue();
        apply(exported, existing(source.dataSourceId()), preview.path("token").asText());
        assertThat(snapshot()).isEqualTo(before);
        assertThat(jdbc.queryForObject("select max_range_days from table_info where data_source_id = ? and name = ?",
            Integer.class, source.dataSourceId(), "orders")).isEqualTo(31);
    }

    @Test
    void anExistingServiceKeepsItsLiveCallTimeoutAndItsScopes() throws Exception {
        Fixture source = source("live");
        jdbc.update("update mcp_service set status = 'PUBLISHED' where id = ?", source.serviceId());
        JsonNode exported = export(source.dataSourceId());
        ObjectNode service = (ObjectNode) exported.path("mcp_services").get(0);
        service.putNull("call_timeout_seconds");
        service.put("description", "导入的说明");
        ObjectNode scope = (ObjectNode) named(service.path("scopes"), "type", "DATA_SOURCE");
        scope.put("access_mode", "SCHEMA_SCOPE");
        scope.putArray("allowed_schemas").add("mes");
        String scopeQuery = """
            select access_mode, cast(allowed_schemas as varchar(1000)) as allowed_schemas, updated_at
            from mcp_service_data_scope where service_id = ? order by scope_type
            """;
        List<Map<String, Object>> scopesBefore = jdbc.queryForList(scopeQuery, source.serviceId());

        JsonNode preview = preview(exported, existing(source.dataSourceId()));
        assertThat(categories(preview).get("mcp_services").path("updated").asInt()).isEqualTo(1);
        assertThat(codes(preview.path("warnings")))
            .containsExactly("MCP_CALL_TIMEOUT_KEPT", "MCP_SCOPE_KEPT", "MCP_SERVICES_STAY_DRAFT");
        assertThat(preview.path("warnings").get(0).path("message").asText()).contains(source.code());
        assertThat(preview.path("warnings").get(1).path("message").asText()).contains(source.code(), "MES live");

        apply(exported, existing(source.dataSourceId()), preview.path("token").asText());
        Map<String, Object> stored = jdbc.queryForMap(
            "select call_timeout_seconds, status, description from mcp_service where id = ?", source.serviceId());
        assertThat(((Number) stored.get("call_timeout_seconds")).intValue()).isEqualTo(45);
        assertThat(stored.get("status")).isEqualTo("PUBLISHED");
        assertThat(stored.get("description")).isEqualTo("导入的说明");
        assertThat(jdbc.queryForList(scopeQuery, source.serviceId())).isEqualTo(scopesBefore);
    }

    @Test
    void aMissingTableIsSkippedWithEverythingThatDependsOnIt() throws Exception {
        Fixture source = source("gap");
        JsonNode exported = export(source.dataSourceId());
        jdbc.update("update mcp_service set code = ? where id = ?", "sales-gap-origin", source.serviceId());
        catalog.remove("customers");

        JsonNode preview = preview(exported, newTarget("MES gap"));
        Map<String, JsonNode> counts = categories(preview);
        assertThat(counts.get("tables").path("created").asInt()).isEqualTo(1);
        assertThat(counts.get("tables").path("skipped").asInt()).isEqualTo(1);
        assertThat(counts.get("concepts").path("created").asInt()).isEqualTo(1);
        assertThat(counts.get("mcp_services").path("created").asInt()).isEqualTo(1);
        String subject = source.subjectName();
        assertThat(skips(preview)).containsExactly(
            "tables|mes.customers|TABLE_MISSING_IN_TARGET",
            "subjects|" + subject + " / table mes.customers|DEPENDS_ON_SKIPPED",
            "relations|" + subject + " / relation mes.orders.customer_id -> mes.customers.id|DEPENDS_ON_SKIPPED",
            "concepts|" + subject + " / concept customer|DEPENDS_ON_SKIPPED",
            "concept_relations|" + subject + " / concept relation order -> customer (placed_by)|DEPENDS_ON_SKIPPED",
            "metrics|" + subject + " / metric order_amount|DEPENDS_ON_SKIPPED",
            "validation_cases|" + subject + " / validation case Amount runs|DEPENDS_ON_SKIPPED");
        assertThat(preview.path("skipped").get(0).path("reason").asText()).contains("mes.customers");
        assertThat(codes(preview.path("warnings")))
            .containsExactly("CUSTOM_TOOL_SQL_UNCHECKED", "MCP_SERVICES_STAY_DRAFT");

        String chinese = previewCall(exported, newTarget("MES gap"), "zh-CN").andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(JsonUtils.parseJson(chinese).path("skipped").get(0).path("reason").asText())
            .isEqualTo("目标数据库中不存在表 mes.customers");

        String copy = apply(exported, newTarget("MES gap"), preview.path("token").asText())
            .path("data_source_id").asText();
        assertThat(jdbc.queryForList("select name from table_info where data_source_id = ?", String.class, copy))
            .containsExactly("orders");
        assertThat(jdbc.queryForObject("select count(*) from metric where datasource_id = ?", Integer.class, copy))
            .isZero();
    }

    @Test
    void subjectsWhoseNameMatchesSeveralTargetSubjectsAreSkippedAsAmbiguous() throws Exception {
        Fixture source = source("twin");
        JsonNode exported = export(source.dataSourceId());
        signIn();
        try {
            var twin = new Subject();
            twin.setName(source.subjectName());
            twin.setDatasourceId(source.dataSourceId());
            twin.setCreatedBy(owner.getId());
            subjects.createSubject(twin);
        } finally {
            RequestContext.clear();
        }

        JsonNode preview = preview(exported, existing(source.dataSourceId()));
        assertThat(skips(preview)).containsExactly(
            "subjects|" + source.subjectName() + "|AMBIGUOUS_MATCH",
            "mcp_services|" + source.code() + "|DEPENDS_ON_SKIPPED");
        Map<String, JsonNode> counts = categories(preview);
        assertThat(counts.get("metrics").path("unchanged").asInt() + counts.get("metrics").path("skipped").asInt())
            .isZero();
        assertThat(counts.get("tables").path("unchanged").asInt()).isEqualTo(2);
    }

    @Test
    void anMcpServiceCodeUsedOutsideTheTargetIsReportedAsTaken() throws Exception {
        Fixture source = source("taken");
        JsonNode preview = preview(export(source.dataSourceId()), newTarget("MES taken"));
        assertThat(skips(preview)).containsExactly("mcp_services|" + source.code() + "|MCP_CODE_TAKEN");
        assertThat(categories(preview).get("subjects").path("created").asInt()).isEqualTo(1);
    }

    @Test
    void applyRejectsATokenThatNoLongerMatchesTheTarget() throws Exception {
        Fixture source = source("stale");
        JsonNode exported = export(source.dataSourceId());
        String token = preview(exported, existing(source.dataSourceId())).path("token").asText();
        jdbc.update("update subject set description = ? where id = ?", "Edited after preview", source.subjectId());

        applyCall(exported, existing(source.dataSourceId()), token)
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SM042"));
        assertThat(jdbc.queryForObject("select description from subject where id = ?", String.class,
            source.subjectId())).isEqualTo("Edited after preview");
    }

    @Test
    void aFailureDuringApplyLeavesNoDataSourceRowsOrSearchDocuments() throws Exception {
        Fixture source = source("fail");
        JsonNode exported = export(source.dataSourceId());
        jdbc.update("update mcp_service set code = ? where id = ?", "sales-fail-origin", source.serviceId());
        String token = preview(exported, newTarget("MES fail copy")).path("token").asText();
        Map<String, Integer> before = rowCounts();
        doThrow(new DatiException(ErrorCode.INVALID_PARAMETER, "injected failure"))
            .when(validationCases).createCase(anyString(), any(ValidationCase.class));
        clearInvocations(search);

        applyCall(exported, newTarget("MES fail copy"), token)
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("CM001"));

        assertThat(rowCounts()).isEqualTo(before);
        assertThat(jdbc.queryForObject("select count(*) from data_source where name = 'MES fail copy'", Integer.class))
            .isZero();
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<SemanticSearchDocument>> written = ArgumentCaptor.forClass(List.class);
        verify(search, atLeastOnce()).saveBatch(written.capture());
        List<SemanticSearchDocument> documents = written.getAllValues().stream().flatMap(List::stream).toList();
        assertThat(documents).extracting(SemanticSearchDocument::getType)
            .contains(SemanticEntityType.TABLE, SemanticEntityType.FIELD, SemanticEntityType.SUBJECT);
        for (SemanticSearchDocument document : documents) {
            if (document.getType() == SemanticEntityType.SUBJECT) {
                assertThat(search.search(document.getEntity().getSubjectId(), source.subjectName(),
                    Set.of(SemanticEntityType.SUBJECT), 10)).isEmpty();
            } else {
                assertThat(search.findByTableIdAndType(document.getEntity().getTableId(), document.getType(), 10))
                    .as(document.getId()).isEmpty();
            }
        }
    }

    @Test
    void semanticPackageEndpointsRequireAdministratorRegardlessOfDataSourceGrants() throws Exception {
        Fixture source = source("acl");
        JsonNode exported = export(source.dataSourceId());
        String outsider = key(user("package-outsider").getId());
        String outsiderId = jdbc.queryForObject("select id from users where name = 'package-outsider'", String.class);

        http.perform(get("/v1/data-sources/" + source.dataSourceId() + "/semantic-package")
            .header(HttpHeaders.AUTHORIZATION, outsider)).andExpect(status().isForbidden());
        post(outsider, "/v1/semantic-packages/preview", body(exported, existing(source.dataSourceId()), null), null)
            .andExpect(status().isForbidden());
        grant(source.dataSourceId(), outsiderId, "VIEW");
        http.perform(get("/v1/data-sources/" + source.dataSourceId() + "/semantic-package")
            .header(HttpHeaders.AUTHORIZATION, outsider)).andExpect(status().isForbidden());
        post(outsider, "/v1/semantic-packages/apply",
            body(exported, existing(source.dataSourceId()), "0".repeat(64)), null).andExpect(status().isForbidden());

        post(outsider, "/v1/semantic-packages/preview", body(exported, newTarget("MES outsider"), null), null)
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("PM001"));
        jdbc.update("update resource_acl set permission = 'EDIT' where resource_id = ? and principal_id = ?",
            source.dataSourceId(), outsiderId);
        http.perform(get("/v1/data-sources/" + source.dataSourceId() + "/semantic-package")
            .header(HttpHeaders.AUTHORIZATION, outsider)).andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("PM001"));
        post(outsider, "/v1/semantic-packages/preview", body(exported, newTarget("MES outsider edit"), null), null)
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("PM001"));
    }

    @Test
    void rejectsFilesThatAreNotSemanticPackagesAndNewerVersions() throws Exception {
        Fixture source = source("format");
        JsonNode exported = export(source.dataSourceId());
        ((ObjectNode) exported).put("format", "something-else");
        previewCall(exported, existing(source.dataSourceId()), null)
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("SM040"));
        ((ObjectNode) exported).put("format", "xiaoai.semantic-package").put("version", 2);
        previewCall(exported, existing(source.dataSourceId()), null)
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("SM041"));
    }

    @Test
    void aDataSourceWithoutSemanticsExportsAnEmptyPackageNamedInUtf8() throws Exception {
        signIn();
        String dataSourceId;
        try {
            var connection = new DataSource();
            connection.setName("生产库");
            connection.setType(DbType.MYSQL);
            connection.setJdbcUrl(SOURCE_URL);
            connection.setUsername("reader");
            connection.setPassword(SOURCE_SECRET);
            connection.setCreatedBy(owner.getId());
            dataSourceId = dataSources.addDataSource(connection);
        } finally {
            RequestContext.clear();
        }

        http.perform(get("/v1/data-sources/" + dataSourceId + "/semantic-package")
                .header(HttpHeaders.AUTHORIZATION, ownerKey))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION,
                containsString("filename*=UTF-8''%E7%94%9F%E4%BA%A7%E5%BA%93-semantic-")))
            .andExpect(jsonPath("$.tables").isEmpty())
            .andExpect(jsonPath("$.subjects").isEmpty())
            .andExpect(jsonPath("$.mcp_services").isEmpty());
    }

    // ── fixture ──

    /** A data source with every kind of semantic asset and an MCP service scoped to it. */
    private Fixture source(String tag) throws Exception {
        signIn();
        try {
            var connection = new DataSource();
            connection.setName("MES " + tag);
            connection.setType(DbType.MYSQL);
            connection.setJdbcUrl(SOURCE_URL);
            connection.setUsername(SOURCE_USER);
            connection.setPassword(SOURCE_SECRET);
            connection.setCreatedBy(owner.getId());
            String dataSourceId = dataSources.addDataSource(connection);
            tableService.batchAddTables(dataSourceId, List.of(addTable("orders"), addTable("customers")));
            Map<String, TableInfoPO> byName = tables.findByDataSourceId(dataSourceId).stream()
                .collect(Collectors.toMap(TableInfoPO::getName, Function.identity()));
            String orders = byName.get("orders").getId();
            String customers = byName.get("customers").getId();

            var tableInfo = new TableInfo();
            tableInfo.setDescription("订单事实表");
            tableInfo.setAliases(List.of("order"));
            tableInfo.setTimeColumn("created_at");
            tableInfo.setTimeWindowRequired(true);
            tableInfo.setMaxRangeDays(31);
            tableService.updateTable(dataSourceId, orders, tableInfo);
            ColumnInfoPO statusColumn = columns.findByTableId(orders).stream()
                .filter(column -> column.getName().equals("status")).findFirst().orElseThrow();
            var columnInfo = new ColumnInfo();
            columnInfo.setDescription("订单状态");
            columnInfo.setAliases(List.of("state"));
            columnInfo.setExtractValueEnabled(true);
            columnService.updateColumn(dataSourceId, orders, statusColumn.getId(), columnInfo);
            valueService.saveValues(dataSourceId, orders, statusColumn.getId(),
                List.of(value("PAID", List.of("已支付")), value("OPEN", List.of())), null);

            var subject = new Subject();
            subject.setName("Sales " + tag);
            subject.setDescription("销售主题");
            subject.setAliases(List.of("sales"));
            subject.setDatasourceId(dataSourceId);
            subject.setCreatedBy(owner.getId());
            String subjectId = subjects.createSubject(subject).getId();
            subjects.addTableToSubject(subjectId, orders);
            subjects.addTableToSubject(subjectId, customers);

            var term = new Term();
            term.setSubjectId(subjectId);
            term.setName("销售额");
            term.setDescription("已支付订单金额");
            term.setAliases(List.of("GMV"));
            String termId = terms.createTerm(term).getId();
            terms.linkEntity(termId, TermRelationType.FIELD, orders, "amount");
            terms.linkEntity(termId, TermRelationType.TABLE, orders, null);

            var join = new TableRelation();
            join.setFactTableId(orders);
            join.setFactColumn("customer_id");
            join.setDimensionTableId(customers);
            join.setDimensionColumn("id");
            join.setDescription("订单关联客户");
            String joinId = relations.createRelation(subjectId, join).getId();

            String actor = owner.getId();
            Concept order = ontology.createConcept(subjectId, new Concept(null, null, "order", "订单", "一笔订单",
                List.of("单据"), orders, "id", null, actor, actor));
            Concept customer = ontology.createConcept(subjectId, new Concept(null, null, "customer", "客户",
                "下单的客户", List.of(), customers, "id", "name", actor, actor));
            ontology.createRelation(subjectId, new ConceptRelation(null, null, order.id(), customer.id(), "placed_by",
                ConceptRelation.Cardinality.MANY_TO_ONE, "订单由客户下达", joinId, actor, actor));

            var metric = new Metric();
            metric.setCode("order_amount");
            metric.setName("订单金额");
            metric.setFactSchema("mes");
            metric.setFactTableName("orders");
            metric.setMeasureExpression("SUM(amount)");
            metric.setTimeField("created_at");
            metric.setConceptId(order.id());
            metric.setAllowedDimensions(List.of("region"));
            metric.setDimensionMappings(List.of(new MetricDimension("region", "mes", "customers", "region", "区域")));
            metric.setCreatedBy(actor);
            String metricId = metrics.createMetric(subjectId, metric).getId();
            var validation = new ValidationCase();
            validation.setName("Amount runs");
            validation.setMetricId(metricId);
            validation.setQuestion("订单金额是多少？");
            validation.setAssertionType("EXECUTION_SUCCESS");
            validation.setCreatedBy(actor);
            validationCases.createCase(subjectId, validation);

            var service = new McpService();
            service.setCode("sales-" + tag);
            service.setName("Sales service " + tag);
            service.setDescription("销售问数");
            service.setCreatedBy(actor);
            String serviceId = services.createMcpService(service, List.of(
                scope(McpDataScopeType.DATA_SOURCE, dataSourceId), scope(McpDataScopeType.SUBJECT, subjectId)));
            access.updatePolicy(serviceId, List.of("10.0.0.0/8"), 45);
            var sqlConfig = new ToolConfig.ExecuteSqlConfig();
            sqlConfig.setTimeout(60);
            tools.updatePrebuiltTool(serviceId, McpToolType.EXECUTE_SQL, sqlConfig, true);
            var tool = new McpCustomTool();
            tool.setName("customers_in_region");
            tool.setDescription("按区域列出客户");
            var toolConfig = new ToolConfig.ParamSqlConfig();
            toolConfig.setDataSourceId(dataSourceId);
            toolConfig.setSqlTemplate("SELECT id FROM mes.customers WHERE region = {{region}}");
            toolConfig.setParameters(new ArrayList<>(List.of(
                new ToolParameter("region", "String", true, null, "区域"))));
            tool.setConfig(toolConfig);
            tool.setCreatedBy(actor);
            tools.createCustomTool(serviceId, tool);
            var prompt = new McpPrompt();
            prompt.setName("weekly");
            prompt.setDescription("周报");
            prompt.setContent("分析 {{week}} 的销售");
            var parameter = new PromptParameter();
            parameter.setName("week");
            parameter.setRequired(true);
            prompt.setParameters(new ArrayList<>(List.of(parameter)));
            prompt.setCreatedBy(actor);
            prompts.createPrompt(serviceId, prompt);
            return new Fixture(dataSourceId, subjectId, subject.getName(), serviceId, service.getCode());
        } finally {
            RequestContext.clear();
        }
    }

    private void signIn() {
        RequestContext.setUser(owner);
    }

    private static AddTableRequest addTable(String name) {
        var request = new AddTableRequest();
        request.setSchema("mes");
        request.setName(name);
        return request;
    }

    private static ColumnValueService.ValueItem value(String text, List<String> synonyms) {
        var item = new ColumnValueService.ValueItem();
        item.setValue(text);
        item.setSynonyms(new ArrayList<>(synonyms));
        return item;
    }

    private static McpServiceDataScope scope(McpDataScopeType type, String referenceId) {
        var scope = new McpServiceDataScope();
        scope.setScopeType(type);
        scope.setReferenceId(referenceId);
        return scope;
    }

    private User user(String login) {
        return user(login, UserRole.USER);
    }

    private User user(String login, UserRole role) {
        var user = new User();
        user.setName(login);
        user.setDisplayName(login);
        user.setRole(role);
        var saved = users.save(UserMapper.toUserPO(user, "unused"));
        user.setId(saved.getId());
        return user;
    }

    private String key(String userId) {
        return "Bearer " + keys.create(userId, "semantic package test", null).plaintext();
    }

    private void enableRowPolicy(String dataSourceId, String schema, String table) {
        insertRowPolicy(dataSourceId, schema, table, true);
    }

    private void insertRowPolicy(String dataSourceId, String schema, String table, boolean enabled) {
        jdbc.update("""
            insert into row_policy (id, data_source_id, schema_name, table_name, predicate, enabled,
                                    created_at, updated_at)
            values (?, ?, ?, ?, ?, ?, current_timestamp, current_timestamp)
            """, UUID.randomUUID().toString(), dataSourceId, schema, table, "status = 'PAID'", enabled);
    }

    private void grant(String dataSourceId, String userId, String permission) {
        jdbc.update("""
            insert into resource_acl (id, resource_id, principal_id, principal_type, resource_type, permission,
                                      created_at, updated_at)
            values (?, ?, ?, 'USER', 'DATA_SOURCE', ?, current_timestamp, current_timestamp)
            """, UUID.randomUUID().toString(), dataSourceId, userId, permission);
    }

    // ── HTTP ──

    private JsonNode export(String dataSourceId) throws Exception {
        return JsonUtils.parseJson(http.perform(get("/v1/data-sources/" + dataSourceId + "/semantic-package")
                .header(HttpHeaders.AUTHORIZATION, ownerKey))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode preview(JsonNode semanticPackage, Map<String, Object> target) throws Exception {
        return JsonUtils.parseJson(previewCall(semanticPackage, target, null).andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private ResultActions previewCall(JsonNode semanticPackage, Map<String, Object> target, String language)
            throws Exception {
        return post(ownerKey, "/v1/semantic-packages/preview", body(semanticPackage, target, null), language);
    }

    private JsonNode apply(JsonNode semanticPackage, Map<String, Object> target, String token) throws Exception {
        return JsonUtils.parseJson(applyCall(semanticPackage, target, token).andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private ResultActions applyCall(JsonNode semanticPackage, Map<String, Object> target, String token)
            throws Exception {
        return post(ownerKey, "/v1/semantic-packages/apply", body(semanticPackage, target, token), null);
    }

    private ResultActions post(String auth, String path, String body, String language) throws Exception {
        var request = MockMvcRequestBuilders.post(path)
            .header(HttpHeaders.AUTHORIZATION, auth).contentType(MediaType.APPLICATION_JSON).content(body);
        if (language != null) {
            request.header(HttpHeaders.ACCEPT_LANGUAGE, language);
        }
        return http.perform(request);
    }

    private static String body(JsonNode semanticPackage, Map<String, Object> target, String token) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("package", semanticPackage);
        body.put("target", target);
        if (token != null) {
            body.put("token", token);
        }
        return JsonUtils.toJson(body);
    }

    private static Map<String, Object> newTarget(String name) {
        return Map.of("mode", "NEW", "connection", Map.of("name", name, "jdbc_url", TARGET_URL, "username", "writer",
            "password", "target-secret"));
    }

    private static Map<String, Object> existing(String dataSourceId) {
        return Map.of("mode", "EXISTING", "data_source_id", dataSourceId);
    }

    private static Map<String, JsonNode> categories(JsonNode report) {
        Map<String, JsonNode> result = new HashMap<>();
        report.path("categories").forEach(category -> result.put(category.path("key").asText(), category));
        return result;
    }

    private static List<String> keysOf(JsonNode categories) {
        List<String> result = new ArrayList<>();
        categories.forEach(category -> result.add(category.path("key").asText()));
        return result;
    }

    private static List<String> skips(JsonNode report) {
        List<String> result = new ArrayList<>();
        report.path("skipped").forEach(item -> result.add(item.path("category").asText() + "|"
            + item.path("key").asText() + "|" + item.path("reason_code").asText()));
        return result;
    }

    /** The element of {@code array} whose {@code field} equals {@code value}, or a missing node. */
    private static JsonNode named(JsonNode array, String field, String value) {
        for (JsonNode item : array) {
            if (value.equals(item.path(field).asText())) {
                return item;
            }
        }
        return MissingNode.getInstance();
    }

    private static ObjectNode table(JsonNode semanticPackage, String name) {
        return (ObjectNode) named(semanticPackage.path("tables"), "name", name);
    }

    private static ObjectNode column(JsonNode semanticPackage, String table, String column) {
        return (ObjectNode) named(table(semanticPackage, table).path("columns"), "name", column);
    }

    private String columnId(String dataSourceId, String table, String column) {
        return jdbc.queryForObject("""
            select c.id from column_info c join table_info t on t.id = c.table_id
            where t.data_source_id = ? and t.name = ? and c.name = ?
            """, String.class, dataSourceId, table, column);
    }

    private static List<String> codes(JsonNode warnings) {
        List<String> result = new ArrayList<>();
        warnings.forEach(warning -> result.add(warning.path("code").asText()));
        return result;
    }

    // ── database state ──

    private static final List<String> ASSET_TABLES = List.of("data_source", "table_info", "column_info",
        "column_value", "subject", "subject_table", "term", "term_relation", "table_relation", "semantic_concept",
        "semantic_concept_relation", "metric", "validation_case", "mcp_service", "mcp_service_data_scope",
        "mcp_prebuilt_tool_config", "mcp_custom_tool", "mcp_prompt");

    private List<Map<String, Object>> snapshot() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (String table : ASSET_TABLES) {
            rows.addAll(jdbc.queryForList("select '" + table + "' as t, id, updated_at from " + table + " order by id"));
        }
        return rows;
    }

    private Map<String, Integer> rowCounts() {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String table : ASSET_TABLES) {
            counts.put(table, jdbc.queryForObject("select count(*) from " + table, Integer.class));
        }
        return counts;
    }
}
