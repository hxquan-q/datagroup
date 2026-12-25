package com.dati;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.datasource.domain.model.TableInfo;
import com.dati.datasource.domain.service.ColumnValueService;
import com.dati.datasource.domain.service.ColumnValueService.ValueItem;
import com.dati.datasource.domain.service.JdbcMetaService;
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
import com.dati.semantic.domain.service.SemanticWorkbookExportService;
import com.dati.semantic.domain.service.SemanticWorkbookExportService.Projection;
import com.dati.semantic.domain.service.SemanticWorkbookImportService;
import com.dati.semantic.domain.service.SemanticWorkbookImportService.Applied;
import com.dati.semantic.domain.service.SemanticWorkbookImportService.Preview;
import com.dati.semantic.domain.service.SemanticWorkbookWriter;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.ChangeKind;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.Reason;
import com.dati.semantic.domain.service.SubjectService;
import com.dati.semantic.domain.service.TermService;
import com.dati.semantic.repository.dao.MetricDAO;
import com.dati.semantic.repository.dao.TermDAO;
import com.dati.semantic.repository.dao.TermRelationDAO;
import com.dati.semantic.repository.po.MetricPO;
import com.dati.semantic.repository.po.TermPO;
import com.dati.semantic.repository.po.TermRelationPO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:semantic-workbook-workflow;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000")
@ActiveProfiles("test")
@DisplayName("Semantic workbook Spring H2 workflow integration tests")
class SemanticWorkbookWorkflowIntegrationTest {

    private static final String OWNER_ID = "workbook-owner";
    private static final SecretKey KEY = new SecretKeySpec(
        "integration-test-workbook-signing-key".getBytes(StandardCharsets.UTF_8), "Hmac" + "SHA256");
    private static final String SQL_TEMPLATE =
        "SELECT SUM(amount) FROM sales.orders WHERE created_at >= :_date";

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
    @Autowired private ColumnValueService columnValueService;
    @Autowired private SemanticWorkbookCodec codec;
    @Autowired private SemanticWorkbookExportService exporter;
    @Autowired private SemanticWorkbookImportService importer;
    @Autowired private JdbcTemplate jdbc;
    @MockitoSpyBean private SemanticWorkbookWriter workbookWriter;
    @MockitoSpyBean private JdbcMetaService jdbcMetaService;

    private String suffix;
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
        RequestContext.setUser(user(OWNER_ID, "admin"));

        DataSourcePO dataSource = new DataSourcePO();
        dataSource.setName("WorkbookDS-" + suffix);
        dataSource.setType(DbType.MYSQL);
        dataSource.setJdbcUrl("jdbc:mysql://example.invalid/workbook");
        dataSource.setUserName("reader");
        dataSource.setDefaultSchema("sales");
        dataSource.setCreatedBy(OWNER_ID);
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
        table.setCreatedBy(OWNER_ID);
        tableId = tableInfoDAO.saveAndFlush(table).getId();

        ColumnInfoPO column = new ColumnInfoPO();
        column.setTableId(tableId);
        column.setName("status");
        column.setColumnType("varchar(8)");
        column.setDescription("旧状态描述");
        column.setAliases(new ArrayList<>(List.of("状态")));
        column.setExtractValueEnabled(true);
        column.setCreatedBy(OWNER_ID);
        columnId = columnInfoDAO.saveAndFlush(column).getId();

        ColumnValuePO value = new ColumnValuePO();
        value.setDataSourceId(datasourceId);
        value.setTableId(tableId);
        value.setColumnId(columnId);
        value.setValue("003");
        value.setSynonyms(new ArrayList<>(List.of("已支付")));
        value.setCreatedBy(OWNER_ID);
        value003Id = columnValueDAO.saveAndFlush(value).getId();

        Subject subject = new Subject();
        subject.setName("销售主题-" + suffix);
        subject.setDatasourceId(datasourceId);
        subject.setCreatedBy(OWNER_ID);
        subject.setUpdatedBy(OWNER_ID);
        subjectId = subjectService.createSubject(subject).getId();
        subjectService.addTableToSubject(subjectId, tableId);

        Subject shared = new Subject();
        shared.setName("共享主题-" + suffix);
        shared.setDatasourceId(datasourceId);
        shared.setCreatedBy(OWNER_ID);
        shared.setUpdatedBy(OWNER_ID);
        sharedSubjectId = subjectService.createSubject(shared).getId();
        subjectService.addTableToSubject(sharedSubjectId, tableId);

        Term term = new Term();
        term.setSubjectId(subjectId);
        term.setName("GMV");
        term.setDescription("旧术语说明");
        term.setAliases(new ArrayList<>(List.of("销售额")));
        term.setCreatedBy(OWNER_ID);
        term.setUpdatedBy(OWNER_ID);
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
        metric.setCreatedBy(OWNER_ID);
        metric.setUpdatedBy(OWNER_ID);
        metricId = metricService.createMetric(subjectId, metric).getId();
    }

    @AfterEach
    void tearDown() {
        RequestContext.clear();
    }

    @Test
    @DisplayName("Export, preview, apply, and fresh re-export persist once and remain idempotent")
    void exportPreviewApplyAndFreshReexportAreIdempotent() {
        byte[] exported = exporter.export(subjectId, KEY);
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
            "name", "新名", "description", "新口径", "aliases", "销售额,营收", "owner", "new-owner"));
        List<Row> uploaded = edited(baseline.rows(), edits);
        uploaded.add(newValueRow(nextRowNumber(uploaded, Sheet.VALUE), "007", "七"));
        uploaded.add(newTermRow(nextRowNumber(uploaded, Sheet.TERM), "净额", "净销售额", "sales.orders.status"));
        uploaded.add(newMetricRow(nextRowNumber(uploaded, Sheet.METRIC), newMetricCode, "新指标需求"));
        byte[] editedBytes = codec.write(new SemanticWorkbook(uploaded, baseline.metadata()));

        Preview preview = importer.preview(subjectId, editedBytes, KEY);

        assertThat(preview.plan().skips()).isEmpty();
        assertThat(preview.plan().changes()).filteredOn(change -> change.kind() == ChangeKind.FIELD
            && change.sheet() == Sheet.METRIC).hasSize(4);
        assertThat(preview.plan().changes()).filteredOn(change -> change.kind() == ChangeKind.METRIC_REQUIREMENT)
            .singleElement().satisfies(change -> {
                assertThat(change.naturalKey()).isEqualTo(newMetricCode);
                assertThat(change.cells()).containsEntry("name", "新指标需求");
            });
        int expectedCreated = (int) preview.plan().changes().stream()
            .filter(change -> change.kind() == ChangeKind.NEW_TERM || change.kind() == ChangeKind.NEW_VALUE)
            .count();
        int expectedUpdated = (int) preview.plan().changes().stream()
            .filter(change -> change.kind() == ChangeKind.FIELD).count();
        assertThat(expectedCreated).isEqualTo(2);
        assertThat(tableInfoDAO.findById(tableId).orElseThrow().getDescription()).isEqualTo("旧订单描述");
        assertThat(metricDAO.findById(metricId).orElseThrow().getRevision()).isEqualTo(1);
        assertThat(columnValueDAO.findByColumnId(columnId)).hasSize(1);
        assertThat(termDAO.findBySubjectId(subjectId)).hasSize(1);
        assertThat(metricDAO.findBySubjectId(subjectId)).hasSize(1);

        Applied applied = importer.apply(subjectId, editedBytes, preview.previewToken(), KEY, OWNER_ID);

        assertThat(applied.created()).isEqualTo(expectedCreated);
        assertThat(applied.updated()).isEqualTo(expectedUpdated);
        assertThat(applied.skipped()).isZero();

        TableInfoPO table = tableInfoDAO.findById(tableId).orElseThrow();
        assertThat(table.getDescription()).isEqualTo("新订单描述");
        assertThat(table.getAliases()).containsExactly("订单", "单据");
        assertThat(table.getTimeColumn()).isEqualTo("created_at");
        assertThat(table.isTimeWindowRequired()).isTrue();
        assertThat(table.getMaxRangeDays()).isEqualTo(30);
        assertThat(table.isSqlBlocked()).isTrue();

        ColumnInfoPO column = columnInfoDAO.findById(columnId).orElseThrow();
        assertThat(column.getDescription()).isEqualTo("新状态描述");
        assertThat(column.getAliases()).containsExactly("状态");
        assertThat(column.getColumnType()).isEqualTo("varchar(8)");
        assertThat(column.isExtractValueEnabled()).isTrue();

        List<ColumnValuePO> values = columnValueDAO.findByColumnId(columnId);
        assertThat(values).extracting(ColumnValuePO::getValue).containsExactlyInAnyOrder("003", "007");
        ColumnValuePO existing = values.stream().filter(item -> "003".equals(item.getValue())).findFirst().orElseThrow();
        assertThat(existing.getId()).isEqualTo(value003Id);
        assertThat(existing.getSynonyms()).containsExactly("已支付", "支付完成");
        ColumnValuePO added = values.stream().filter(item -> "007".equals(item.getValue())).findFirst().orElseThrow();
        assertThat(added.getSynonyms()).containsExactly("七");

        TermPO existingTerm = termDAO.findById(termId).orElseThrow();
        assertThat(existingTerm.getName()).isEqualTo("GMV");
        assertThat(existingTerm.getDescription()).isEqualTo("新术语说明");
        List<TermRelationPO> existingLinks = termRelationDAO.findByTermId(termId);
        assertThat(existingLinks).extracting(TermRelationPO::getEntityType, TermRelationPO::getTableId,
                TermRelationPO::getFieldName)
            .containsExactlyInAnyOrder(
                tuple(TermRelationType.FIELD, tableId, "status"),
                tuple(TermRelationType.TABLE, tableId, null));
        TermPO addedTerm = termDAO.findBySubjectId(subjectId).stream()
            .filter(item -> "净额".equals(item.getName())).findFirst().orElseThrow();
        assertThat(addedTerm.getDescription()).isEqualTo("新术语说明");
        assertThat(addedTerm.getAliases()).containsExactly("净销售额");
        assertThat(termRelationDAO.findByTermId(addedTerm.getId()))
            .extracting(TermRelationPO::getEntityType, TermRelationPO::getTableId, TermRelationPO::getFieldName)
            .containsExactly(tuple(TermRelationType.FIELD, tableId, "status"));

        MetricPO metric = metricDAO.findById(metricId).orElseThrow();
        assertThat(metric.getName()).isEqualTo("新名");
        assertThat(metric.getDescription()).isEqualTo("新口径");
        assertThat(metric.getAliases()).containsExactly("销售额", "营收");
        assertThat(metric.getOwner()).isEqualTo("new-owner");
        assertThat(metric.getRevision()).isEqualTo(2);
        assertTechnicalMetricPreserved(metric);
        assertThat(metricDAO.findBySubjectId(subjectId)).hasSize(1);
        assertThat(metricDAO.findBySubjectIdAndCode(subjectId, newMetricCode)).isEmpty();

        byte[] freshBytes = exporter.export(subjectId, KEY);
        SemanticWorkbook fresh = codec.read(freshBytes);
        assertThat(fresh.rows()).filteredOn(row -> row.sheet() == Sheet.VALUE)
            .extracting(row -> row.cells().get("value")).containsExactlyInAnyOrder("003", "007");
        assertThat(fresh.rows()).filteredOn(row -> row.sheet() == Sheet.TERM)
            .extracting(row -> row.cells().get("name")).containsExactlyInAnyOrder("GMV", "净额");

        Preview repeatPreview = importer.preview(subjectId, freshBytes, KEY);
        assertThat(repeatPreview.plan().changes()).isEmpty();
        assertThat(repeatPreview.plan().skips()).isEmpty();
        assertThat(repeatPreview.warnings()).isEmpty();
        Applied repeated = importer.apply(subjectId, freshBytes, repeatPreview.previewToken(), KEY, OWNER_ID);
        assertThat(repeated.created()).isZero();
        assertThat(repeated.updated()).isZero();
        assertThat(repeated.skipped()).isZero();
        assertThat(metricDAO.findById(metricId).orElseThrow().getRevision()).isEqualTo(2);
        assertThat(columnValueDAO.findByColumnId(columnId)).hasSize(2);
        assertThat(termDAO.findBySubjectId(subjectId)).hasSize(2);
        assertThat(metricDAO.findBySubjectId(subjectId)).hasSize(1);
    }

    @Test
    @DisplayName("A preview token becomes stale after a real concurrent edit and overwrites nothing")
    void stalePreviewAfterRealEditIsRejectedWithoutOverwriting() {
        byte[] exported = exporter.export(subjectId, KEY);
        SemanticWorkbook baseline = codec.read(exported);
        Map<String, Map<String, String>> edits = new LinkedHashMap<>();
        edits.put(identity(Sheet.TABLE, tableId), cells("description", "Excel 表描述"));
        edits.put(identity(Sheet.COLUMN, columnId), cells("description", "Excel 列描述"));
        byte[] editedBytes = codec.write(new SemanticWorkbook(
            edited(baseline.rows(), edits), baseline.metadata()));
        Preview preview = importer.preview(subjectId, editedBytes, KEY);

        TableInfoPO stored = tableInfoDAO.findById(tableId).orElseThrow();
        TableInfo external = TableMapper.toTableInfo(stored);
        external.setDescription("系统并发描述");
        external.setUpdatedBy(OWNER_ID);
        tableService.updateTable(datasourceId, tableId, external);

        assertThatThrownBy(() -> importer.apply(
            subjectId, editedBytes, preview.previewToken(), KEY, OWNER_ID))
            .isInstanceOfSatisfying(DatiException.class, error -> {
                assertThat(error.getStatus()).isEqualTo(409);
                assertThat(error.getCode()).isEqualTo(ErrorCode.SM_PACKAGE_PREVIEW_STALE);
            });

        TableInfoPO table = tableInfoDAO.findById(tableId).orElseThrow();
        assertThat(table.getDescription()).isEqualTo("系统并发描述");
        assertThat(table.getAliases()).containsExactly("订单");
        assertThat(table.getTimeColumn()).isEqualTo("created_at");
        assertThat(columnInfoDAO.findById(columnId).orElseThrow().getDescription()).isEqualTo("旧状态描述");
        assertThat(columnValueDAO.findById(value003Id).orElseThrow().getSynonyms()).containsExactly("已支付");
        assertThat(termDAO.findById(termId).orElseThrow().getDescription()).isEqualTo("旧术语说明");
        assertThat(metricDAO.findById(metricId).orElseThrow().getRevision()).isEqualTo(1);
    }

    @Test
    @DisplayName("Subject editor without datasource edit skips shared writes and still applies terms and metrics")
    void subjectEditorWithoutDatasourceEditSkipsSharedWritesButAppliesTermsAndMetrics() {
        String editorId = "editor-" + suffix;
        saveAcl(ResourceType.SUBJECT, subjectId, editorId, Permission.EDIT);
        saveAcl(ResourceType.DATA_SOURCE, datasourceId, editorId, Permission.VIEW);
        RequestContext.setUser(user(editorId, "editor-" + suffix));

        Projection projection = exporter.current(subjectId);
        assertThat(projection.canEditDatasource()).isFalse();

        byte[] exported = exporter.export(subjectId, KEY);
        SemanticWorkbook baseline = codec.read(exported);
        Map<String, Map<String, String>> edits = new LinkedHashMap<>();
        edits.put(identity(Sheet.TABLE, tableId), cells("description", "表修改应跳过"));
        edits.put(identity(Sheet.COLUMN, columnId), cells("description", "列修改应跳过"));
        edits.put(identity(Sheet.VALUE, value003Id), cells("synonyms", "码值修改应跳过"));
        edits.put(identity(Sheet.TERM, termId), cells("description", "允许的术语修改"));
        edits.put(identity(Sheet.METRIC, metricId), cells("name", "允许的指标名称", "description", "允许的指标口径"));
        List<Row> uploaded = edited(baseline.rows(), edits);
        uploaded.add(newValueRow(nextRowNumber(uploaded, Sheet.VALUE), "007", "新码值"));
        byte[] editedBytes = codec.write(new SemanticWorkbook(uploaded, baseline.metadata()));

        Preview preview = importer.preview(subjectId, editedBytes, KEY);

        assertThat(preview.plan().changes()).hasSize(3);
        assertThat(preview.plan().changes()).allSatisfy(change -> {
            assertThat(change.kind()).isEqualTo(ChangeKind.FIELD);
            assertThat(change.sheet()).isIn(Sheet.TERM, Sheet.METRIC);
        });
        assertThat(preview.plan().skips()).hasSize(4);
        assertThat(preview.plan().skips()).allSatisfy(skip -> {
            assertThat(skip.reason()).isEqualTo(Reason.NOT_PERMITTED);
            assertThat(skip.sheet()).isIn(Sheet.TABLE, Sheet.COLUMN, Sheet.VALUE);
        });

        Applied applied = importer.apply(subjectId, editedBytes, preview.previewToken(), KEY, editorId);

        assertThat(applied.created()).isZero();
        assertThat(applied.updated()).isEqualTo(3);
        assertThat(applied.skipped()).isEqualTo(4);
        assertThat(tableInfoDAO.findById(tableId).orElseThrow().getDescription()).isEqualTo("旧订单描述");
        assertThat(tableInfoDAO.findById(tableId).orElseThrow().getTimeColumn()).isEqualTo("created_at");
        assertThat(columnInfoDAO.findById(columnId).orElseThrow().getDescription()).isEqualTo("旧状态描述");
        assertThat(columnInfoDAO.findById(columnId).orElseThrow().isExtractValueEnabled()).isTrue();
        assertThat(columnValueDAO.findByColumnId(columnId)).singleElement().satisfies(value -> {
            assertThat(value.getId()).isEqualTo(value003Id);
            assertThat(value.getSynonyms()).containsExactly("已支付");
        });
        assertThat(termDAO.findById(termId).orElseThrow().getDescription()).isEqualTo("允许的术语修改");
        MetricPO metric = metricDAO.findById(metricId).orElseThrow();
        assertThat(metric.getName()).isEqualTo("允许的指标名称");
        assertThat(metric.getDescription()).isEqualTo("允许的指标口径");
        assertThat(metric.getRevision()).isEqualTo(2);
        assertThat(metric.getOwner()).isEqualTo("old-owner");
        assertTechnicalMetricPreserved(metric);
    }

    @Test
    @DisplayName("Manual term and value creation reject duplicates while preserving scoped edits and legacy duplicates")
    void manualCreationRejectsDuplicatesAndPreservesLegacyDuplicates() {
        Term manual = term(subjectId, "SecondGMV", "手工术语");
        String manualId = termService.createTerm(manual).getId();
        assertDuplicate(() -> termService.createTerm(term(subjectId, "SecondGMV", "重复术语")));
        assertThat(termsNamed(subjectId, "SecondGMV")).singleElement()
            .extracting(TermPO::getId).isEqualTo(manualId);

        String otherSubjectTermId = termService.createTerm(term(sharedSubjectId, "SecondGMV", "其他主题")).getId();
        assertThat(termsNamed(sharedSubjectId, "SecondGMV")).singleElement()
            .extracting(TermPO::getId).isEqualTo(otherSubjectTermId);

        termService.deleteTerm(manualId);
        assertThat(termsNamed(subjectId, "SecondGMV")).isEmpty();
        String recreatedId = termService.createTerm(term(subjectId, "SecondGMV", "删除后重加")).getId();
        assertThat(termsNamed(subjectId, "SecondGMV")).singleElement()
            .extracting(TermPO::getId).isEqualTo(recreatedId);

        TermPO legacyOne = legacyTerm(subjectId, "LegacyGMV", "历史一");
        TermPO legacyTwo = legacyTerm(subjectId, "LegacyGMV", "历史二");
        termDAO.saveAndFlush(legacyOne);
        termDAO.saveAndFlush(legacyTwo);
        assertThat(termsNamed(subjectId, "LegacyGMV")).hasSize(2);
        assertDuplicate(() -> termService.createTerm(term(subjectId, "LegacyGMV", "第三份")));
        assertThat(termsNamed(subjectId, "LegacyGMV")).hasSize(2);
        Term patch = new Term();
        patch.setDescription("历史保留更新");
        patch.setUpdatedBy(OWNER_ID);
        termService.updateTerm(legacyOne.getId(), patch);
        assertThat(termsNamed(subjectId, "LegacyGMV")).hasSize(2);
        assertThat(termDAO.findById(legacyOne.getId()).orElseThrow().getDescription())
            .isEqualTo("历史保留更新");

        columnValueService.saveValues(datasourceId, tableId, columnId,
            List.of(valueItem(null, "017", List.of("十七"))), null);
        assertDuplicate(() -> columnValueService.saveValues(datasourceId, tableId, columnId,
            List.of(valueItem(null, "017", List.of("重复"))), null));
        assertThat(valuesWith(columnId, "017")).singleElement();

        assertDuplicate(() -> columnValueService.saveValues(datasourceId, tableId, columnId,
            List.of(valueItem(null, "018", List.of()), valueItem(null, "018", List.of())), null));
        assertThat(valuesWith(columnId, "018")).isEmpty();

        ColumnInfoPO otherColumn = new ColumnInfoPO();
        otherColumn.setTableId(tableId);
        otherColumn.setName("other_status");
        otherColumn.setColumnType("varchar(8)");
        otherColumn.setExtractValueEnabled(true);
        otherColumn.setCreatedBy(OWNER_ID);
        String otherColumnId = columnInfoDAO.saveAndFlush(otherColumn).getId();
        columnValueService.saveValues(datasourceId, tableId, otherColumnId,
            List.of(valueItem(null, "017", List.of("其他列"))), null);
        assertThat(valuesWith(otherColumnId, "017")).singleElement();

        ColumnValuePO existing003 = columnValueDAO.findById(value003Id).orElseThrow();
        columnValueService.saveValues(datasourceId, tableId, columnId, List.of(
            valueItem(existing003.getId(), "003", List.of("已支付", "已结算")),
            valueItem(null, "019", List.of("十九"))
        ), null);
        ColumnValuePO updated003 = columnValueDAO.findById(value003Id).orElseThrow();
        assertThat(updated003.getSynonyms()).containsExactly("已支付", "已结算");
        assertThat(valuesWith(columnId, "019")).singleElement();

        String first017Id = valuesWith(columnId, "017").getFirst().getId();
        columnValueService.saveValues(datasourceId, tableId, columnId, List.of(), List.of(first017Id));
        assertThat(valuesWith(columnId, "017")).isEmpty();
        columnValueService.saveValues(datasourceId, tableId, columnId,
            List.of(valueItem(null, "017", List.of("删除后重加"))), null);
        assertThat(valuesWith(columnId, "017")).singleElement().satisfies(value -> {
            assertThat(value.getId()).isNotEqualTo(first017Id);
            assertThat(value.getSynonyms()).containsExactly("删除后重加");
        });

        ColumnValuePO legacyValueOne = legacyValue(columnId, "LEG", "历史码值一");
        ColumnValuePO legacyValueTwo = legacyValue(columnId, "LEG", "历史码值二");
        columnValueDAO.saveAndFlush(legacyValueOne);
        columnValueDAO.saveAndFlush(legacyValueTwo);
        assertThat(valuesWith(columnId, "LEG")).hasSize(2);
        columnValueService.saveValues(datasourceId, tableId, columnId,
            List.of(valueItem(legacyValueOne.getId(), "LEG", List.of("历史保留更新"))), null);
        assertThat(valuesWith(columnId, "LEG")).hasSize(2);
        assertThat(columnValueDAO.findById(legacyValueOne.getId()).orElseThrow().getSynonyms())
            .containsExactly("历史保留更新");
    }

    @Test
    @DisplayName("Manual creates reject duplicates added by a workbook import")
    void manualCreatesRejectDuplicatesAddedByWorkbookImport() {
        byte[] exported = exporter.export(subjectId, KEY);
        SemanticWorkbook baseline = codec.read(exported);
        List<Row> uploaded = new ArrayList<>(baseline.rows());
        uploaded.add(newTermRow(nextRowNumber(uploaded, Sheet.TERM),
            "SecondGMV", "导入别名", "sales.orders.status"));
        uploaded.add(newValueRow(nextRowNumber(uploaded, Sheet.VALUE), "017", "导入码值"));
        byte[] editedBytes = codec.write(new SemanticWorkbook(uploaded, baseline.metadata()));
        Preview preview = importer.preview(subjectId, editedBytes, KEY);

        Applied applied = importer.apply(subjectId, editedBytes, preview.previewToken(), KEY, OWNER_ID);

        assertThat(applied.created()).isEqualTo(2);
        assertThat(termsNamed(subjectId, "SecondGMV")).singleElement();
        assertThat(valuesWith(columnId, "017")).singleElement();
        assertDuplicate(() -> termService.createTerm(term(subjectId, "SecondGMV", "手工重名")));
        assertDuplicate(() -> columnValueService.saveValues(datasourceId, tableId, columnId,
            List.of(valueItem(null, "017", List.of("手工重复"))), null));
        assertThat(termsNamed(subjectId, "SecondGMV")).singleElement();
        assertThat(valuesWith(columnId, "017")).singleElement();
    }

    @Test
    @DisplayName("Concurrent workbook and manual term creates serialize on the parent subject without duplicates")
    void concurrentWorkbookAndManualTermCreatesNeverDuplicate() throws Exception {
        byte[] exported = exporter.export(subjectId, KEY);
        SemanticWorkbook baseline = codec.read(exported);
        List<Row> uploaded = new ArrayList<>(baseline.rows());
        uploaded.add(newTermRow(nextRowNumber(uploaded, Sheet.TERM), "RaceGMV", "竞态别名", "sales.orders.status"));
        byte[] editedBytes = codec.write(new SemanticWorkbook(uploaded, baseline.metadata()));
        Preview preview = importer.preview(subjectId, editedBytes, KEY);

        CountDownLatch writerEntered = new CountDownLatch(1);
        CountDownLatch releaseWriter = new CountDownLatch(1);
        AtomicReference<Integer> workbookSession = new AtomicReference<>();
        doAnswer(invocation -> {
            workbookSession.set(jdbc.queryForObject("select session_id()", Integer.class));
            writerEntered.countDown();
            if (!releaseWriter.await(10, TimeUnit.SECONDS)) {
                throw new AssertionError("Timed out waiting to release the workbook writer");
            }
            return invocation.callRealMethod();
        }).when(workbookWriter).write(anyString(), any(), any(), anyString());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Attempt> workbook = pool.submit(() -> attempt(
                () -> importer.apply(subjectId, editedBytes, preview.previewToken(), KEY, OWNER_ID)));
            if (!writerEntered.await(10, TimeUnit.SECONDS)) {
                workbook.get(20, TimeUnit.SECONDS);
                throw new AssertionError("Workbook import did not reach the writer");
            }
            Future<Attempt> manual = pool.submit(() -> attempt(
                () -> termService.createTerm(term(subjectId, "RaceGMV", "手工竞态"))));
            boolean blocked = awaitBlockedBy(workbookSession.get(), 5);
            releaseWriter.countDown();
            Attempt workbookAttempt = workbook.get(20, TimeUnit.SECONDS);
            Attempt manualAttempt = manual.get(20, TimeUnit.SECONDS);

            assertThat(blocked).as("manual term create waits on the workbook subject lock").isTrue();
            assertExactlyOneSucceeded(workbookAttempt, manualAttempt);
            assertThat(termsNamed(subjectId, "RaceGMV")).singleElement();
        } finally {
            releaseWriter.countDown();
            pool.shutdownNow();
            reset(workbookWriter);
        }
    }

    @Test
    @DisplayName("Concurrent workbook and manual value creates serialize on the parent column without duplicates")
    void concurrentWorkbookAndManualValueCreatesNeverDuplicate() throws Exception {
        byte[] exported = exporter.export(subjectId, KEY);
        SemanticWorkbook baseline = codec.read(exported);
        List<Row> uploaded = new ArrayList<>(baseline.rows());
        uploaded.add(newValueRow(nextRowNumber(uploaded, Sheet.VALUE), "019", "竞态码值"));
        byte[] editedBytes = codec.write(new SemanticWorkbook(uploaded, baseline.metadata()));
        Preview preview = importer.preview(subjectId, editedBytes, KEY);

        CountDownLatch writerEntered = new CountDownLatch(1);
        CountDownLatch releaseWriter = new CountDownLatch(1);
        AtomicReference<Integer> workbookSession = new AtomicReference<>();
        doAnswer(invocation -> {
            workbookSession.set(jdbc.queryForObject("select session_id()", Integer.class));
            writerEntered.countDown();
            if (!releaseWriter.await(10, TimeUnit.SECONDS)) {
                throw new AssertionError("Timed out waiting to release the workbook writer");
            }
            return invocation.callRealMethod();
        }).when(workbookWriter).write(anyString(), any(), any(), anyString());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Attempt> workbook = pool.submit(() -> attempt(
                () -> importer.apply(subjectId, editedBytes, preview.previewToken(), KEY, OWNER_ID)));
            if (!writerEntered.await(10, TimeUnit.SECONDS)) {
                workbook.get(20, TimeUnit.SECONDS);
                throw new AssertionError("Workbook import did not reach the writer");
            }
            Future<Attempt> manual = pool.submit(() -> attempt(
                () -> columnValueService.saveValues(datasourceId, tableId, columnId,
                    List.of(valueItem(null, "019", List.of("手工竞态"))), null)));
            boolean blocked = awaitBlockedBy(workbookSession.get(), 5);
            releaseWriter.countDown();
            Attempt workbookAttempt = workbook.get(20, TimeUnit.SECONDS);
            Attempt manualAttempt = manual.get(20, TimeUnit.SECONDS);

            assertThat(blocked).as("manual column value create waits on the workbook column lock").isTrue();
            assertExactlyOneSucceeded(workbookAttempt, manualAttempt);
            assertThat(valuesWith(columnId, "019")).singleElement();
        } finally {
            releaseWriter.countDown();
            pool.shutdownNow();
            reset(workbookWriter);
        }
    }

    @Test
    @DisplayName("Concurrent extraction and workbook value creation leave one value for the column")
    void concurrentExtractionAndWorkbookValueCreateNeverDuplicate() throws Exception {
        byte[] exported = exporter.export(subjectId, KEY);
        SemanticWorkbook baseline = codec.read(exported);
        List<Row> uploaded = new ArrayList<>(baseline.rows());
        uploaded.add(newValueRow(nextRowNumber(uploaded, Sheet.VALUE), "077", "竞态码值"));
        byte[] editedBytes = codec.write(new SemanticWorkbook(uploaded, baseline.metadata()));
        Preview preview = importer.preview(subjectId, editedBytes, KEY);

        CountDownLatch sampleEntered = new CountDownLatch(1);
        CountDownLatch releaseSample = new CountDownLatch(1);
        doAnswer(invocation -> {
            sampleEntered.countDown();
            if (!releaseSample.await(10, TimeUnit.SECONDS)) {
                throw new AssertionError("Timed out waiting to release column value sampling");
            }
            return List.of("077");
        }).when(jdbcMetaService).sampleColumnValues(
            eq(datasourceId), eq("sales"), eq("orders"), eq("status"), anyInt());

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Attempt> extraction = pool.submit(() -> attempt(() -> {
                try {
                    columnValueService.extractValues(datasourceId, tableId, columnId, false);
                } catch (java.sql.SQLException error) {
                    throw new IllegalStateException(error);
                }
            }));
            if (!sampleEntered.await(10, TimeUnit.SECONDS)) {
                extraction.get(20, TimeUnit.SECONDS);
                throw new AssertionError("Extraction did not reach the external sampler");
            }
            Applied applied = importer.apply(subjectId, editedBytes, preview.previewToken(), KEY, OWNER_ID);
            assertThat(applied.created()).isEqualTo(1);
            assertThat(valuesWith(columnId, "077")).singleElement();

            releaseSample.countDown();
            Attempt extractionAttempt = extraction.get(20, TimeUnit.SECONDS);
            assertThat(extractionAttempt.succeeded()).isTrue();
            assertThat(valuesWith(columnId, "077")).singleElement();
        } finally {
            releaseSample.countDown();
            pool.shutdownNow();
            reset(jdbcMetaService);
        }
    }

    private boolean awaitBlockedBy(int blockerSession, int seconds) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        while (System.nanoTime() < deadline) {
            Integer blocked = jdbc.queryForObject(
                "select count(*) from information_schema.sessions where blocker_id = ?",
                Integer.class, blockerSession);
            if (blocked != null && blocked > 0) {
                return true;
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
        }
        return false;
    }

    private Attempt attempt(Runnable action) {
        RequestContext.setUser(user(OWNER_ID, "admin"));
        try {
            action.run();
            return Attempt.completed();
        } catch (DatiException error) {
            return Attempt.failed(error);
        } finally {
            RequestContext.clear();
        }
    }

    private static void assertExactlyOneSucceeded(Attempt workbook, Attempt manual) {
        assertThat(workbook.succeeded() ^ manual.succeeded()).isTrue();
        DatiException failure = workbook.succeeded() ? manual.error() : workbook.error();
        assertThat(failure).isNotNull();
        assertThat(failure.getCode()).isIn(ErrorCode.INVALID_PARAMETER, ErrorCode.SM_PACKAGE_PREVIEW_STALE);
    }

    private static void assertDuplicate(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(DatiException.class,
            error -> assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER));
    }

    private static Term term(String subjectId, String name, String description) {
        Term term = new Term();
        term.setSubjectId(subjectId);
        term.setName(name);
        term.setDescription(description);
        term.setCreatedBy(OWNER_ID);
        term.setUpdatedBy(OWNER_ID);
        return term;
    }

    private static TermPO legacyTerm(String subjectId, String name, String description) {
        TermPO term = new TermPO();
        term.setSubjectId(subjectId);
        term.setName(name);
        term.setDescription(description);
        term.setCreatedBy(OWNER_ID);
        term.setUpdatedBy(OWNER_ID);
        return term;
    }

    private List<TermPO> termsNamed(String subjectId, String name) {
        return termDAO.findBySubjectId(subjectId).stream()
            .filter(term -> name.equals(term.getName())).toList();
    }

    private static ValueItem valueItem(String id, String value, List<String> synonyms) {
        ValueItem item = new ValueItem();
        item.setId(id);
        item.setValue(value);
        item.setSynonyms(new ArrayList<>(synonyms));
        return item;
    }

    private ColumnValuePO legacyValue(String columnId, String value, String synonym) {
        ColumnValuePO item = new ColumnValuePO();
        item.setDataSourceId(datasourceId);
        item.setTableId(tableId);
        item.setColumnId(columnId);
        item.setValue(value);
        item.setSynonyms(new ArrayList<>(List.of(synonym)));
        item.setCreatedBy(OWNER_ID);
        return item;
    }

    private List<ColumnValuePO> valuesWith(String columnId, String value) {
        return columnValueDAO.findByColumnId(columnId).stream()
            .filter(item -> value.equals(item.getValue())).toList();
    }

    private record Attempt(boolean succeeded, DatiException error) {
        private static Attempt completed() {
            return new Attempt(true, null);
        }

        private static Attempt failed(DatiException error) {
            return new Attempt(false, error);
        }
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

    private static void assertTechnicalMetricPreserved(MetricPO metric) {
        assertThat(metric.getGrain()).isEqualTo("day");
        assertThat(metric.getFactSchema()).isEqualTo("sales");
        assertThat(metric.getFactTableName()).isEqualTo("orders");
        assertThat(metric.getMeasureExpression()).isEqualTo("SUM(amount)");
        assertThat(metric.getSqlTemplate()).isEqualTo(SQL_TEMPLATE);
        assertThat(metric.getTimeField()).isEqualTo("created_at");
        assertThat(metric.getTimeZone()).isEqualTo("Asia/Shanghai");
        assertThat(metric.getAllowedDimensions()).containsExactly("region");
        assertThat(metric.getDimensionMappings()).singleElement().satisfies(dimension -> {
            assertThat(dimension.getName()).isEqualTo("region");
            assertThat(dimension.getSchema()).isEqualTo("sales");
            assertThat(dimension.getTableName()).isEqualTo("orders");
            assertThat(dimension.getColumn()).isEqualTo("region");
        });
        assertThat(metric.getParameters()).singleElement().satisfies(parameter -> {
            assertThat(parameter.getName()).isEqualTo("currency");
            assertThat(parameter.getType()).isEqualTo("string");
            assertThat(parameter.getDefaultValue()).isEqualTo("CNY");
        });
        assertThat(metric.getTimeout()).isEqualTo(45);
        assertThat(metric.getMaxRows()).isEqualTo(250);
    }

    private static User user(String id, String name) {
        User user = new User();
        user.setId(id);
        user.setName(name);
        if ("admin".equals(name)) {
            user.setRole(UserRole.ADMIN);
        }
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
