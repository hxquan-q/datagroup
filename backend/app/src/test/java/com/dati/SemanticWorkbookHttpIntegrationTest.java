package com.dati;

import com.dati.auth.domain.model.UserRole;
import com.dati.auth.authentication.User;
import com.dati.auth.domain.service.ApiKeyService;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.mapper.UserMapper;
import com.dati.base.RequestContext;
import com.dati.common.JsonUtils;
import com.dati.datasource.domain.model.TableInfo;
import com.dati.datasource.domain.service.TableService;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.ColumnValueDAO;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.mapper.TableMapper;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.ColumnValuePO;
import com.dati.datasource.repository.po.DataSourcePO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.db.DbType;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.PrincipalType;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.repository.dao.ResourceAclDAO;
import com.dati.permission.repository.po.ResourceAclPO;
import com.dati.semantic.domain.TermRelationType;
import com.dati.semantic.domain.model.Metric;
import com.dati.semantic.domain.model.MetricDimension;
import com.dati.semantic.domain.model.MetricParameter;
import com.dati.semantic.domain.model.SemanticWorkbook;
import com.dati.semantic.domain.model.SemanticWorkbook.Row;
import com.dati.semantic.domain.model.SemanticWorkbook.Sheet;
import com.dati.semantic.domain.model.Subject;
import com.dati.semantic.domain.model.Term;
import com.dati.semantic.domain.service.MetricService;
import com.dati.semantic.domain.service.SemanticWorkbookCodec;
import com.dati.semantic.domain.service.SemanticWorkbookSigningKey;
import com.dati.semantic.domain.service.SubjectService;
import com.dati.semantic.domain.service.TermService;
import com.dati.semantic.repository.dao.MetricDAO;
import com.dati.semantic.repository.dao.TermDAO;
import com.dati.semantic.repository.dao.TermRelationDAO;
import com.dati.semantic.repository.po.MetricPO;
import com.dati.semantic.repository.po.TermPO;
import com.dati.semantic.search.SemanticSearchDocument;
import com.dati.semantic.search.SemanticSearchEngine;
import com.dati.semantic.server.controller.SemanticWorkbookController;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.util.unit.DataSize;
import tools.jackson.databind.JsonNode;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(
    properties = "spring.datasource.url=jdbc:h2:mem:semantic-workbook-http;MODE=MySQL;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
@DisplayName("Semantic workbook HTTP multipart integration tests")
class SemanticWorkbookHttpIntegrationTest {

    private static final String XLSX_CONTENT_TYPE =
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final SecretKey SIGNING_KEY = new SecretKeySpec(
        "http-integration-fixture-workbook-key".getBytes(StandardCharsets.UTF_8),
        "HmacSHA256");
    private static final String SQL_TEMPLATE =
        "SELECT SUM(amount) FROM sales.orders WHERE created_at >= :_date";

    @MockitoBean private SemanticWorkbookSigningKey signingKey;
    @MockitoSpyBean private SemanticSearchEngine search;
    @Autowired private MockMvc http;
    @Autowired private Environment environment;
    @Autowired private UserRepository users;
    @Autowired private ApiKeyService keys;
    @Autowired private DataSourceDAO dataSourceDAO;
    @Autowired private TableInfoDAO tableInfoDAO;
    @Autowired private ColumnInfoDAO columnInfoDAO;
    @Autowired private ColumnValueDAO columnValueDAO;
    @Autowired private SubjectService subjectService;
    @Autowired private TermService termService;
    @Autowired private MetricService metricService;
    @Autowired private TableService tableService;
    @Autowired private TermDAO termDAO;
    @Autowired private TermRelationDAO termRelationDAO;
    @Autowired private MetricDAO metricDAO;
    @Autowired private ResourceAclDAO resourceAclDAO;
    @Autowired private SemanticWorkbookCodec codec;

    private String suffix;
    private User owner;
    private String ownerKey;
    private String datasourceId;
    private String tableId;
    private String columnId;
    private String value003Id;
    private String subjectId;
    private String sharedSubjectId;
    private String termId;
    private String metricId;

    @BeforeEach
    void setUp() {
        suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        owner = user("workbook-http-owner-" + suffix, UserRole.ADMIN);
        ownerKey = "Bearer " + keys.create(owner.getId(), "semantic workbook http test", null).plaintext();
        when(signingKey.get()).thenReturn(SIGNING_KEY);
        RequestContext.setUser(owner);
        try {
            DataSourcePO dataSource = new DataSourcePO();
            dataSource.setName("WorkbookHttpDS-" + suffix);
            dataSource.setType(DbType.MYSQL);
            dataSource.setJdbcUrl("jdbc:mysql://example.invalid/workbook");
            dataSource.setUserName("reader");
            dataSource.setDefaultSchema("sales");
            dataSource.setCreatedBy(owner.getId());
            datasourceId = dataSourceDAO.saveAndFlush(dataSource).getId();

            TableInfoPO table = new TableInfoPO();
            table.setDataSourceId(datasourceId);
            table.setSchema("sales");
            table.setName("orders");
            table.setDescription("旧订单描述");
            table.setAliases(new ArrayList<>(List.of("订单")));
            table.setTimeColumn("created_at");
            table.setTimeWindowRequired(true);
            table.setMaxRangeDays(30);
            table.setSqlBlocked(true);
            table.setCreatedBy(owner.getId());
            tableId = tableInfoDAO.saveAndFlush(table).getId();

            ColumnInfoPO column = new ColumnInfoPO();
            column.setTableId(tableId);
            column.setName("status");
            column.setColumnType("varchar(8)");
            column.setDescription("旧状态描述");
            column.setAliases(new ArrayList<>(List.of("状态")));
            column.setExtractValueEnabled(true);
            column.setCreatedBy(owner.getId());
            columnId = columnInfoDAO.saveAndFlush(column).getId();

            ColumnValuePO value = new ColumnValuePO();
            value.setDataSourceId(datasourceId);
            value.setTableId(tableId);
            value.setColumnId(columnId);
            value.setValue("003");
            value.setSynonyms(new ArrayList<>(List.of("已支付")));
            value.setCreatedBy(owner.getId());
            value003Id = columnValueDAO.saveAndFlush(value).getId();

            Subject subject = new Subject();
            subject.setName("销售主题-" + suffix);
            subject.setDatasourceId(datasourceId);
            subject.setCreatedBy(owner.getId());
            subject.setUpdatedBy(owner.getId());
            subjectId = subjectService.createSubject(subject).getId();
            subjectService.addTableToSubject(subjectId, tableId);

            Subject shared = new Subject();
            shared.setName("共享主题-" + suffix);
            shared.setDatasourceId(datasourceId);
            shared.setCreatedBy(owner.getId());
            shared.setUpdatedBy(owner.getId());
            sharedSubjectId = subjectService.createSubject(shared).getId();
            subjectService.addTableToSubject(sharedSubjectId, tableId);

            Term term = new Term();
            term.setSubjectId(subjectId);
            term.setName("GMV");
            term.setDescription("旧术语说明");
            term.setAliases(new ArrayList<>(List.of("销售额")));
            term.setCreatedBy(owner.getId());
            term.setUpdatedBy(owner.getId());
            termId = termService.createTerm(term).getId();
            termService.linkEntity(termId, TermRelationType.FIELD, tableId, "status");

            Metric metric = new Metric();
            metric.setCode("gmv");
            metric.setName("旧名");
            metric.setDescription("旧口径");
            metric.setAliases(new ArrayList<>(List.of("销售额")));
            metric.setOwner("old-owner");
            metric.setGrain("day");
            metric.setFactSchema("sales");
            metric.setFactTableName("orders");
            metric.setTimeField("created_at");
            metric.setTimeZone("Asia/Shanghai");
            metric.setAllowedDimensions(new ArrayList<>(List.of("region")));
            metric.setDimensionMappings(new ArrayList<>(List.of(
                new MetricDimension("region", "sales", "orders", "region", "区域"))));
            metric.setMeasureExpression("SUM(amount)");
            metric.setSqlTemplate(SQL_TEMPLATE);
            metric.setParameters(new ArrayList<>(List.of(
                new MetricParameter("currency", "string", false, "CNY", "币种"))));
            metric.setTimeout(45);
            metric.setMaxRows(250);
            metric.setCreatedBy(owner.getId());
            metric.setUpdatedBy(owner.getId());
            metricId = metricService.createMetric(subjectId, metric).getId();
        } finally {
            RequestContext.clear();
        }
    }

    @AfterEach
    void tearDown() {
        RequestContext.clear();
    }

    @Test
    @DisplayName("downloads, previews without writing, applies multipart changes and returns counts")
    void downloadPreviewAndApplyThroughMultipartHttp() throws Exception {
        byte[] exported = download(ownerKey);
        SemanticWorkbook baseline = codec.read(exported);
        String newMetricCode = "new_metric_" + suffix;

        Map<String, Map<String, String>> edits = new LinkedHashMap<>();
        edits.put(identity(Sheet.TABLE, tableId), cells(
            "description", "新订单描述", "aliases", "订单,单据"));
        edits.put(identity(Sheet.COLUMN, columnId), cells(
            "description", "新状态描述"));
        edits.put(identity(Sheet.VALUE, value003Id), cells(
            "synonyms", "已支付,支付完成"));
        edits.put(identity(Sheet.TERM, termId), cells(
            "description", "新术语说明", "links", "sales.orders,sales.orders.status"));
        edits.put(identity(Sheet.METRIC, metricId), cells(
            "name", "新名", "owner", "new-owner"));
        List<Row> uploaded = edited(baseline.rows(), edits);
        uploaded.add(newValueRow(nextRowNumber(uploaded, Sheet.VALUE), "007", "七"));
        uploaded.add(newTermRow(nextRowNumber(uploaded, Sheet.TERM), "净额", "净销售额", "sales.orders.status"));
        uploaded.add(newMetricRow(nextRowNumber(uploaded, Sheet.METRIC), newMetricCode, "新指标需求"));
        byte[] editedBytes = codec.write(new SemanticWorkbook(uploaded, baseline.metadata()));

        String previewBody = previewRequest(editedBytes, ownerKey)
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode preview = JsonUtils.parseJson(previewBody);

        assertThat(preview.path("preview_token").asText()).isNotBlank();
        assertThat(preview.path("rows").isArray()).isTrue();
        assertThat(preview.path("warnings").isArray()).isTrue();
        assertThat(preview.path("new_metric_requests").isArray()).isTrue();
        List<JsonNode> tableUpdates = new ArrayList<>();
        for (JsonNode row : preview.path("rows")) {
            assertThat(row.path("sheet").asText()).isNotBlank();
            assertThat(row.has("row_number")).isTrue();
            assertThat(row.path("object_name").asText()).isNotBlank();
            assertThat(row.path("action").asText()).isNotBlank();
            assertThat(row.has("field")).isTrue();
            assertThat(row.has("old_value")).isTrue();
            assertThat(row.has("new_value")).isTrue();
            assertThat(row.has("reason")).isTrue();
            if ("TABLE".equals(row.path("sheet").asText())
                && "UPDATE".equals(row.path("action").asText())) {
                tableUpdates.add(row);
            }
        }
        assertThat(tableUpdates).hasSize(2);
        assertThat(tableUpdates).extracting(row -> row.path("row_number").asInt()).containsOnly(2);
        assertThat(tableUpdates).extracting(row -> row.path("field").asText())
            .containsExactlyInAnyOrder("description", "aliases");
        assertThat(tableUpdates).extracting(row -> row.path("old_value").asText())
            .containsExactlyInAnyOrder("旧订单描述", "订单");
        assertThat(tableUpdates).extracting(row -> row.path("new_value").asText())
            .containsExactlyInAnyOrder("新订单描述", "订单,单据");
        assertThat(preview.path("warnings").toString()).contains("共享主题-" + suffix);
        assertThat(preview.path("new_metric_requests").size()).isEqualTo(1);
        JsonNode metricRequest = preview.path("new_metric_requests").get(0);
        assertThat(metricRequest.has("code")).isTrue();
        assertThat(metricRequest.has("name")).isTrue();
        assertThat(metricRequest.has("description")).isTrue();
        assertThat(metricRequest.path("code").asText()).isEqualTo(newMetricCode);
        assertThat(metricRequest.path("name").asText()).isEqualTo("新指标需求");
        assertThat(metricRequest.path("description").asText()).isEqualTo("新指标需求");
        assertThat(previewBody).doesNotContain(tableId, columnId, value003Id, termId, metricId);

        assertThat(tableInfoDAO.findById(tableId).orElseThrow().getDescription()).isEqualTo("旧订单描述");
        assertThat(columnInfoDAO.findById(columnId).orElseThrow().getDescription()).isEqualTo("旧状态描述");
        assertThat(columnValueDAO.findById(value003Id).orElseThrow().getSynonyms()).containsExactly("已支付");
        assertThat(termDAO.findById(termId).orElseThrow().getDescription()).isEqualTo("旧术语说明");
        assertThat(metricDAO.findById(metricId).orElseThrow().getName()).isEqualTo("旧名");
        assertThat(columnValueDAO.findByColumnId(columnId)).hasSize(1);
        assertThat(termDAO.findBySubjectId(subjectId)).hasSize(1);
        assertThat(metricDAO.findBySubjectId(subjectId)).hasSize(1);

        String applyBody = applyRequest(editedBytes, preview.path("preview_token").asText(), ownerKey)
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode applied = JsonUtils.parseJson(applyBody);

        assertThat(applied.has("created")).isTrue();
        assertThat(applied.has("updated")).isTrue();
        assertThat(applied.has("skipped")).isTrue();
        assertThat(applied.path("created").asInt()).isEqualTo(2);
        assertThat(applied.path("updated").asInt()).isEqualTo(8);
        assertThat(applied.path("skipped").asInt()).isZero();
        assertThat(applied.path("index_sync_warning").isMissingNode()
            || applied.path("index_sync_warning").isNull()).isTrue();

        TableInfoPO table = tableInfoDAO.findById(tableId).orElseThrow();
        assertThat(table.getDescription()).isEqualTo("新订单描述");
        assertThat(table.getAliases()).containsExactly("订单", "单据");
        assertThat(table.getUpdatedBy()).isEqualTo(owner.getId());
        assertThat(table.getTimeColumn()).isEqualTo("created_at");
        assertThat(columnInfoDAO.findById(columnId).orElseThrow().getDescription()).isEqualTo("新状态描述");
        List<ColumnValuePO> values = columnValueDAO.findByColumnId(columnId);
        assertThat(values).extracting(ColumnValuePO::getValue).containsExactlyInAnyOrder("003", "007");
        assertThat(values.stream().filter(value -> "003".equals(value.getValue())).findFirst().orElseThrow()
            .getSynonyms()).containsExactly("已支付", "支付完成");
        assertThat(values.stream().filter(value -> "007".equals(value.getValue())).findFirst().orElseThrow()
            .getSynonyms()).containsExactly("七");
        TermPO term = termDAO.findById(termId).orElseThrow();
        assertThat(term.getDescription()).isEqualTo("新术语说明");
        assertThat(termRelationDAO.findByTermId(termId))
            .extracting(relation -> relation.getEntityType().name() + ":" + relation.getFieldName())
            .containsExactlyInAnyOrder("FIELD:status", "TABLE:null");
        TermPO addedTerm = termDAO.findBySubjectId(subjectId).stream()
            .filter(item -> "净额".equals(item.getName())).findFirst().orElseThrow();
        assertThat(addedTerm.getCreatedBy()).isEqualTo(owner.getId());
        assertThat(termRelationDAO.findByTermId(addedTerm.getId()))
            .extracting(relation -> relation.getEntityType() + ":" + relation.getFieldName())
            .containsExactly("FIELD:status");
        MetricPO metric = metricDAO.findById(metricId).orElseThrow();
        assertThat(metric.getName()).isEqualTo("新名");
        assertThat(metric.getOwner()).isEqualTo("new-owner");
        assertThat(metric.getRevision()).isEqualTo(2);
        assertThat(metric.getGrain()).isEqualTo("day");
        assertThat(metric.getFactTableName()).isEqualTo("orders");
        assertThat(metric.getSqlTemplate()).isEqualTo(SQL_TEMPLATE);
        assertThat(metricDAO.findBySubjectId(subjectId)).hasSize(1);
        assertThat(metricDAO.findBySubjectIdAndCode(subjectId, newMetricCode)).isEmpty();
    }

    @Test
    @DisplayName("rejects a stale preview token with 409 and overwrites nothing")
    void rejectsStalePreviewTokenAndDoesNotOverwrite() throws Exception {
        byte[] exported = download(ownerKey);
        SemanticWorkbook baseline = codec.read(exported);
        Map<String, Map<String, String>> edits = new LinkedHashMap<>();
        edits.put(identity(Sheet.TABLE, tableId), cells("description", "Excel 表描述"));
        byte[] editedBytes = codec.write(new SemanticWorkbook(
            edited(baseline.rows(), edits), baseline.metadata()));
        String previewBody = previewRequest(editedBytes, ownerKey)
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String previewToken = JsonUtils.parseJson(previewBody).path("preview_token").asText();

        RequestContext.setUser(owner);
        try {
            TableInfoPO stored = tableInfoDAO.findById(tableId).orElseThrow();
            TableInfo external = TableMapper.toTableInfo(stored);
            external.setDescription("系统并发描述");
            external.setUpdatedBy(owner.getId());
            tableService.updateTable(datasourceId, tableId, external);
        } finally {
            RequestContext.clear();
        }

        applyRequest(editedBytes, previewToken, ownerKey)
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("SM042"));

        assertThat(tableInfoDAO.findById(tableId).orElseThrow().getDescription())
            .isEqualTo("系统并发描述");
        assertThat(columnValueDAO.findById(value003Id).orElseThrow().getSynonyms())
            .containsExactly("已支付");
        assertThat(termDAO.findById(termId).orElseThrow().getDescription())
            .isEqualTo("旧术语说明");
        assertThat(metricDAO.findById(metricId).orElseThrow().getRevision()).isEqualTo(1);
    }

    @Test
    @DisplayName("keeps invalid requests at 400 and unauthorized reads, previews and applies at 403")
    void enforcesErrorStatusesAndPermissions() throws Exception {
        byte[] exported = download(ownerKey);

        User viewer = user("workbook-http-viewer-" + suffix, UserRole.USER);
        String viewerKey = "Bearer " + keys.create(viewer.getId(), "semantic workbook viewer", null).plaintext();
        saveAcl(ResourceType.SUBJECT, subjectId, viewer.getId(), Permission.VIEW);
        saveAcl(ResourceType.DATA_SOURCE, datasourceId, viewer.getId(), Permission.VIEW);

        http.perform(get("/v1/subjects/{id}/semantic-workbook", subjectId)
                .header(HttpHeaders.AUTHORIZATION, viewerKey))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("PM001"));
        previewRequest(exported, viewerKey)
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("PM001"));
        applyRequest(exported, "any-token", viewerKey)
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("PM001"));
        http.perform(get("/v1/subjects/{id}/semantic-workbook", subjectId))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("AUTH009"));

        previewRequest("not-an-xlsx".getBytes(StandardCharsets.UTF_8), ownerKey)
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("CM001"))
            .andExpect(jsonPath("$.message", containsString("Invalid workbook")));
        previewRequest(new byte[0], ownerKey)
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("CM001"));
        http.perform(MockMvcRequestBuilders.multipart("/v1/subjects/{id}/semantic-workbook/apply", subjectId)
                .file(new MockMultipartFile("file", "semantic.xlsx", XLSX_CONTENT_TYPE, exported))
                .header(HttpHeaders.AUTHORIZATION, ownerKey))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("CM001"));
        applyRequest(exported, "   ", ownerKey)
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("CM001"));
    }

    @Test
    @DisplayName("configures a 10 MiB multipart file limit with envelope headroom and enforces it")
    void enforcesTenMebibyteMultipartBoundary() throws Exception {
        DataSize maxFileSize = DataSize.parse(
            environment.getProperty("spring.servlet.multipart.max-file-size"));
        DataSize maxRequestSize = DataSize.parse(
            environment.getProperty("spring.servlet.multipart.max-request-size"));

        assertThat(maxFileSize.toBytes()).isEqualTo(10L * 1024 * 1024);
        assertThat(maxRequestSize.toBytes()).isGreaterThan(maxFileSize.toBytes());
        assertThat(maxRequestSize.toBytes() - maxFileSize.toBytes()).isGreaterThanOrEqualTo(1024);

        byte[] atLimit = new byte[(int) maxFileSize.toBytes()];
        previewRequest(atLimit, ownerKey)
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("CM001"))
            .andExpect(jsonPath("$.message", containsString("Invalid workbook")))
            .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.not(
                containsString("exceeds 10 MB limit"))));

        byte[] overLimit = new byte[(int) maxFileSize.toBytes() + 1];
        previewRequest(overLimit, ownerKey)
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("CM001"))
            .andExpect(jsonPath("$.message", containsString("exceeds 10 MB limit")));
    }

    @Test
    @DisplayName("returns a stable index sync warning code after saving when index updates fail")
    void returnsStableIndexSyncWarningAfterFailedPostCommitIndexUpdate() throws Exception {
        byte[] exported = download(ownerKey);
        SemanticWorkbook baseline = codec.read(exported);
        Map<String, Map<String, String>> edits = new LinkedHashMap<>();
        edits.put(identity(Sheet.TABLE, tableId), cells("description", "索引失败仍保存"));
        byte[] editedBytes = codec.write(new SemanticWorkbook(
            edited(baseline.rows(), edits), baseline.metadata()));
        String previewBody = previewRequest(editedBytes, ownerKey)
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String previewToken = JsonUtils.parseJson(previewBody).path("preview_token").asText();

        doThrow(new IllegalStateException("raw index backend detail"))
            .when(search).saveBatch(anyList());
        doThrow(new IllegalStateException("raw index backend detail"))
            .when(search).save(any(SemanticSearchDocument.class));

        String applyBody = applyRequest(editedBytes, previewToken, ownerKey)
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode applied = JsonUtils.parseJson(applyBody);

        assertThat(applied.path("created").asInt()).isZero();
        assertThat(applied.path("updated").asInt()).isEqualTo(1);
        assertThat(applied.path("skipped").asInt()).isZero();
        assertThat(applied.path("index_sync_warning").asText()).isEqualTo("INDEX_SYNC_FAILED");
        assertThat(applyBody).doesNotContain("raw index backend detail");
        assertThat(tableInfoDAO.findById(tableId).orElseThrow().getDescription())
            .isEqualTo("索引失败仍保存");
    }

    private byte[] download(String authorization) throws Exception {
        MvcResult result = http.perform(get("/v1/subjects/{id}/semantic-workbook", subjectId)
                .header(HttpHeaders.AUTHORIZATION, authorization))
            .andExpect(status().isOk())
            .andExpect(content().contentType(XLSX_CONTENT_TYPE))
            .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("attachment")))
            .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString(".xlsx")))
            .andReturn();
        byte[] bytes = result.getResponse().getContentAsByteArray();
        assertThat(bytes).isNotEmpty();
        return bytes;
    }

    private ResultActions previewRequest(byte[] content, String authorization) throws Exception {
        return http.perform(multipart("/v1/subjects/{id}/semantic-workbook/preview", subjectId)
            .file(new MockMultipartFile("file", "semantic.xlsx", XLSX_CONTENT_TYPE, content))
            .header(HttpHeaders.AUTHORIZATION, authorization));
    }

    private ResultActions applyRequest(byte[] content, String previewToken, String authorization)
            throws Exception {
        return http.perform(multipart("/v1/subjects/{id}/semantic-workbook/apply", subjectId)
            .file(new MockMultipartFile("file", "semantic.xlsx", XLSX_CONTENT_TYPE, content))
            .param("preview_token", previewToken)
            .header(HttpHeaders.AUTHORIZATION, authorization));
    }

    private void saveAcl(ResourceType type, String resourceId, String userId, Permission permission) {
        ResourceAclPO acl = new ResourceAclPO();
        acl.setResourceType(type);
        acl.setResourceId(resourceId);
        acl.setPrincipalType(PrincipalType.USER);
        acl.setPrincipalId(userId);
        acl.setPermission(permission);
        resourceAclDAO.saveAndFlush(acl);
    }

    private User user(String login, UserRole role) {
        User user = new User();
        user.setName(login);
        user.setDisplayName(login);
        user.setRole(role);
        var saved = users.save(UserMapper.toUserPO(user, "unused"));
        user.setId(saved.getId());
        return user;
    }

    private static List<Row> edited(List<Row> rows, Map<String, Map<String, String>> edits) {
        List<Row> result = new ArrayList<>();
        for (Row row : rows) {
            Map<String, String> changes = edits.get(identity(row.sheet(), row.rowId()));
            result.add(changes == null ? row : withCells(row, changes));
        }
        return result;
    }

    private static Row withCells(Row row, Map<String, String> overrides) {
        Map<String, String> cells = new LinkedHashMap<>(row.cells());
        cells.putAll(overrides);
        return new Row(row.sheet(), row.rowNumber(), row.rowId(), cells);
    }

    private static Row newValueRow(int rowNumber, String value, String synonyms) {
        return row(Sheet.VALUE, rowNumber, "", cells(
            "schema", "sales", "table", "orders", "column", "status",
            "value", value, "synonyms", synonyms));
    }

    private static Row newTermRow(int rowNumber, String name, String aliases, String links) {
        return row(Sheet.TERM, rowNumber, "", cells(
            "name", name, "description", "新术语说明", "aliases", aliases, "links", links));
    }

    private static Row newMetricRow(int rowNumber, String code, String name) {
        return row(Sheet.METRIC, rowNumber, "", cells(
            "code", code, "name", name, "description", "新指标需求", "aliases", "",
            "owner", "", "grain", "", "fact_table", ""));
    }

    private static Row row(Sheet sheet, int rowNumber, String rowId, Map<String, String> cells) {
        return new Row(sheet, rowNumber, rowId, cells);
    }

    private static Map<String, String> cells(String... pairs) {
        Map<String, String> cells = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2) {
            cells.put(pairs[index], pairs[index + 1]);
        }
        return cells;
    }

    private static String identity(Sheet sheet, String rowId) {
        return sheet.name() + '\u0000' + rowId;
    }

    private static int nextRowNumber(List<Row> rows, Sheet sheet) {
        return rows.stream().filter(row -> row.sheet() == sheet)
            .mapToInt(Row::rowNumber).max().orElse(1) + 1;
    }
}
