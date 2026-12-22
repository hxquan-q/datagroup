package com.dati.semantic.domain.service;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.ColumnValueDAO;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.ColumnValuePO;
import com.dati.datasource.repository.po.DataSourcePO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.SemanticWorkbook;
import com.dati.semantic.domain.model.SemanticWorkbook.Row;
import com.dati.semantic.domain.model.SemanticWorkbook.Sheet;
import com.dati.semantic.domain.service.SemanticWorkbookExportService.Projection;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.Change;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.ChangeKind;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.Plan;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.Reason;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.Skip;
import com.dati.semantic.repository.dao.MetricDAO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.semantic.repository.dao.TermDAO;
import com.dati.semantic.repository.dao.ValidationCaseDAO;
import com.dati.semantic.repository.po.MetricPO;
import com.dati.semantic.repository.po.SubjectPO;
import com.dati.semantic.repository.po.SubjectTablePO;
import com.dati.semantic.repository.po.TermPO;
import com.dati.semantic.repository.po.ValidationCasePO;
import com.dati.semantic.server.assembler.SemanticWorkbookPreviewAssembler;
import com.dati.semantic.server.pojo.SemanticWorkbookPreview;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("SemanticWorkbookImportService tests")
class SemanticWorkbookImportServiceTest {

    private static final String SUBJECT_ID = "sub-1";
    private static final String DATASOURCE_ID = "ds-1";
    private static final String USER_ID = "user-1";
    private static final String USER_NAME = "alice";
    private static final String SUBJECT_OWNER = "subject-owner";
    private static final String DATASOURCE_OWNER = "datasource-owner";
    private static final String ACTOR = "actor-1";
    private static final SecretKey KEY = new SecretKeySpec(
        "unit-test-semantic-workbook-key".getBytes(StandardCharsets.UTF_8), "HmacSHA256");

    @Mock private SubjectDAO subjects;
    @Mock private DataSourceDAO dataSources;
    @Mock private SubjectTableDAO subjectTables;
    @Mock private ValidationCaseDAO validationCases;
    @Mock private PermissionService permissions;
    @Mock private SemanticWorkbookExportService exporter;
    @Mock private SemanticWorkbookWriter writer;
    @Mock private PlatformTransactionManager transactionManager;
    @Mock private TableInfoDAO tableInfoDAO;
    @Mock private ColumnInfoDAO columnInfoDAO;
    @Mock private ColumnValueDAO columnValueDAO;
    @Mock private TermDAO termDAO;
    @Mock private MetricDAO metricDAO;
    @Mock private EntityManager entityManager;

    private final SemanticWorkbookCodec codec = new SemanticWorkbookCodec();
    private SemanticWorkbookLock lock;
    private SemanticWorkbookImportService service;
    private User user;
    private SubjectPO subject;
    private DataSourcePO dataSource;
    private TableInfoPO tableOrderPO;
    private ColumnInfoPO columnStatusPO;
    private ColumnValuePO value003PO;
    private TermPO termGmvPO;
    private MetricPO metricGmvPO;

    @BeforeEach
    void setUp() {
        user = new User();
        user.setId(USER_ID);
        user.setName(USER_NAME);
        RequestContext.setUser(user);
        LocaleContextHolder.setLocale(Locale.SIMPLIFIED_CHINESE);

        subject = new SubjectPO();
        subject.setId(SUBJECT_ID);
        subject.setName("销售主题");
        subject.setDatasourceId(DATASOURCE_ID);
        subject.setCreatedBy(SUBJECT_OWNER);
        dataSource = new DataSourcePO();
        dataSource.setId(DATASOURCE_ID);
        dataSource.setCreatedBy(DATASOURCE_OWNER);

        tableOrderPO = new TableInfoPO();
        tableOrderPO.setId("t-orders");
        columnStatusPO = new ColumnInfoPO();
        columnStatusPO.setId("c-status");
        value003PO = new ColumnValuePO();
        value003PO.setId("v-003");
        termGmvPO = new TermPO();
        termGmvPO.setId("term-gmv");
        metricGmvPO = new MetricPO();
        metricGmvPO.setId("metric-gmv");

        when(subjects.findById(SUBJECT_ID)).thenReturn(Optional.of(subject));
        when(dataSources.findById(DATASOURCE_ID)).thenReturn(Optional.of(dataSource));
        when(subjects.findAllById(any())).thenReturn(List.of());
        when(tableInfoDAO.findById("t-orders")).thenReturn(Optional.of(tableOrderPO));
        when(columnInfoDAO.findById("c-status")).thenReturn(Optional.of(columnStatusPO));
        when(columnValueDAO.findById("v-003")).thenReturn(Optional.of(value003PO));
        when(termDAO.findById("term-gmv")).thenReturn(Optional.of(termGmvPO));
        when(metricDAO.findById("metric-gmv")).thenReturn(Optional.of(metricGmvPO));
        when(transactionManager.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
        when(subjectTables.findAll()).thenReturn(List.of());
        when(validationCases.findBySubjectId(SUBJECT_ID)).thenReturn(List.of());

        lock = new SemanticWorkbookLock(subjects, tableInfoDAO, columnInfoDAO,
            columnValueDAO, termDAO, metricDAO, entityManager);
        service = new SemanticWorkbookImportService(subjects, dataSources, subjectTables, validationCases,
            permissions, codec, exporter, writer, lock, transactionManager);
    }

    @AfterEach
    void tearDown() {
        RequestContext.clear();
        LocaleContextHolder.resetLocaleContext();
    }

    @Test
    @DisplayName("Preview plans all sheets, reports shared impact and metric validation impact, and never writes")
    void previewPlansAllSheetsReportsSharedImpactAndMetricImpactWithoutWriting() {
        List<Row> baseline = baselineRows();
        when(exporter.current(SUBJECT_ID)).thenReturn(projection(true, baseline));

        List<Row> uploaded = new ArrayList<>();
        uploaded.add(withCells(baseline.get(0), "description", "新描述", "aliases", "订单,单据"));
        uploaded.add(baseline.get(1));
        uploaded.add(withCells(baseline.get(2), "description", "新状态"));
        uploaded.add(withCells(baseline.get(3), "synonyms", "已支付,完成"));
        uploaded.add(withCells(baseline.get(4), "description", "新说明"));
        uploaded.add(withCells(baseline.get(5), "name", "新名", "description", "新口径"));
        uploaded.add(newValueRow(3, "007"));
        uploaded.add(newTermRow(3, "新术语"));
        uploaded.add(newMetricRow(3, "new_metric", "新指标"));
        byte[] bytes = workbook(baseline, uploaded);

        SubjectPO visible = otherSubject("other-visible", "财务主题", "owner-v");
        SubjectPO hidden = otherSubject("other-hidden", "保密主题", "owner-h");
        when(subjectTables.findAll()).thenReturn(List.of(
            subjectTable(SUBJECT_ID, "t-orders"),
            subjectTable("other-visible", "t-orders"),
            subjectTable("other-visible", "t-orders"),
            subjectTable("other-hidden", "t-orders"),
            subjectTable("other-unrelated", "t-other")));
        when(subjects.findAllById(any())).thenReturn(List.of(visible, hidden));
        when(permissions.can(USER_ID, USER_NAME, ResourceType.SUBJECT, "other-visible",
            Permission.VIEW, "owner-v")).thenReturn(true);
        when(permissions.can(USER_ID, USER_NAME, ResourceType.SUBJECT, "other-hidden",
            Permission.VIEW, "owner-h")).thenReturn(false);
        when(validationCases.findBySubjectId(SUBJECT_ID)).thenReturn(List.of(
            validationCase("case-1", "metric-gmv", null),
            validationCase("case-2", "metric-other", "metric-gmv", true,
                ValidationCaseService.METRIC_RECONCILIATION),
            validationCase("case-3", "metric-other", "metric-other-2"),
            validationCase("case-4", "metric-gmv", "metric-gmv")));

        SemanticWorkbookImportService.Preview preview = service.preview(SUBJECT_ID, bytes, KEY);

        assertThat(preview.previewToken()).matches("[0-9a-f]{64}");
        assertThat(preview.uploadedRows()).hasSize(9);
        List<Change> changes = preview.plan().changes();
        assertThat(changes).filteredOn(change -> change.kind() == ChangeKind.FIELD)
            .extracting(Change::sheet, Change::rowId, Change::field, Change::oldValue, Change::newValue)
            .containsExactly(
                tuple(Sheet.TABLE, "t-orders", "description", "旧描述", "新描述"),
                tuple(Sheet.TABLE, "t-orders", "aliases", "订单", "订单,单据"),
                tuple(Sheet.COLUMN, "c-status", "description", "旧状态", "新状态"),
                tuple(Sheet.VALUE, "v-003", "synonyms", "已支付", "已支付,完成"),
                tuple(Sheet.TERM, "term-gmv", "description", "旧说明", "新说明"),
                tuple(Sheet.METRIC, "metric-gmv", "name", "旧名", "新名"),
                tuple(Sheet.METRIC, "metric-gmv", "description", "旧口径", "新口径"));
        assertThat(changes).filteredOn(change -> change.kind() == ChangeKind.NEW_VALUE).singleElement()
            .satisfies(change -> {
                assertThat(change.sheet()).isEqualTo(Sheet.VALUE);
                assertThat(change.rowNumber()).isEqualTo(3);
                assertThat(change.naturalKey()).isEqualTo("orders.status=007");
                assertThat(change.cells()).containsEntry("value", "007").containsEntry("synonyms", "七");
            });
        assertThat(changes).filteredOn(change -> change.kind() == ChangeKind.NEW_TERM).singleElement()
            .satisfies(change -> {
                assertThat(change.rowNumber()).isEqualTo(3);
                assertThat(change.naturalKey()).isEqualTo("新术语");
                assertThat(change.cells()).containsEntry("links", "orders.status");
            });
        assertThat(changes).filteredOn(change -> change.kind() == ChangeKind.METRIC_REQUIREMENT).singleElement()
            .satisfies(change -> {
                assertThat(change.rowNumber()).isEqualTo(3);
                assertThat(change.naturalKey()).isEqualTo("new_metric");
                assertThat(change.cells()).containsEntry("name", "新指标");
            });
        assertThat(preview.plan().skips()).isEmpty();
        assertThat(preview.warnings()).hasSize(2);
        assertThat(preview.warnings().get(0))
            .contains("财务主题")
            .contains("1 个无查看权限")
            .doesNotContain("保密主题")
            .doesNotContain("other-visible")
            .doesNotContain("other-hidden");
        assertThat(preview.warnings().get(1)).contains("3 个校验用例");

        verify(exporter, times(1)).current(SUBJECT_ID);
        verifyNoInteractions(writer);
        verify(transactionManager).commit(any());
        verify(transactionManager, never()).rollback(any());
        ArgumentCaptor<TransactionDefinition> definition = ArgumentCaptor.forClass(TransactionDefinition.class);
        verify(transactionManager).getTransaction(definition.capture());
        assertThat(definition.getValue().isReadOnly()).isTrue();

        SemanticWorkbookPreview rendered = new SemanticWorkbookPreviewAssembler()
            .toPreview(preview.previewToken(), preview.uploadedRows(), preview.plan(), preview.warnings());
        assertThat(rendered.previewToken()).isEqualTo(preview.previewToken());
        assertThat(rendered.rows().stream().filter(row -> row.action().equals("UPDATE")).count()).isEqualTo(7);
        assertThat(rendered.rows().stream().filter(row -> row.action().equals("CREATE")).count()).isEqualTo(2);
        assertThat(rendered.rows().stream().filter(row -> row.action().equals("UNCHANGED")).count()).isEqualTo(1);
        assertThat(rendered.newMetricRequests()).containsExactly(
            new SemanticWorkbookPreview.NewMetricRequest("new_metric", "新指标", "新指标需求"));
        assertThat(JsonUtils.toJson(rendered)).contains("\"new_metric_requests\"").doesNotContain("\"row_id\"");

        LocaleContextHolder.setLocale(Locale.ENGLISH);
        SemanticWorkbookImportService.Preview english = service.preview(SUBJECT_ID, bytes, KEY);
        assertThat(english.warnings().get(0))
            .contains("may affect other subjects")
            .contains("财务主题")
            .contains("without view access")
            .doesNotContain("保密主题");
        assertThat(english.warnings().get(1)).contains("3 validation case(s)");
        assertThat(english.previewToken()).isEqualTo(preview.previewToken());
    }

    @Test
    @DisplayName("Preview requires subject edit and rejects missing, untrusted, cross-scope and wrong-key baselines")
    void previewRequiresSubjectEditAndRejectsInvalidBaseline() {
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED))
            .when(permissions).requireSubject(subject, Permission.EDIT);
        List<Row> baseline = baselineRows();
        byte[] bytes = workbook(baseline, List.of(withCells(baseline.get(0), "description", "新描述")));

        assertThatThrownBy(() -> service.preview(SUBJECT_ID, bytes, KEY))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED));
        verifyNoInteractions(exporter, writer);

        Mockito.reset(permissions);
        String metadata = SemanticWorkbookBaseline.issue(SUBJECT_ID, DATASOURCE_ID, baseline, KEY);
        List<Row> rows = List.of(baseline.get(0));

        assertPreviewRejected(rows, "");
        assertPreviewRejected(rows, tamper(metadata));
        assertPreviewRejected(rows, SemanticWorkbookBaseline.issue("other-subject", DATASOURCE_ID, baseline, KEY));
        assertPreviewRejected(rows, SemanticWorkbookBaseline.issue(SUBJECT_ID, "other-ds", baseline, KEY));
        SecretKey otherKey = new SecretKeySpec(
            "another-test-workbook-key".getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        assertThatThrownBy(() -> service.preview(SUBJECT_ID, bytesWithMetadata(rows, metadata), otherKey))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER));
        verifyNoInteractions(exporter, writer);
        verify(transactionManager, never()).commit(any());
    }

    @Test
    @DisplayName("Preview skips unauthorized table, column and value changes without exposing current values")
    void previewSkipsUnauthorizedDatasourceChangesWithoutLeakingCurrentValues() {
        List<Row> baseline = List.of(
            tableOrdersRow(), columnStatusRow(), value003Row(), termGmvRow(), metricGmvRow());
        List<Row> current = List.of(
            withCells(tableOrdersRow(), "description", "系统当前敏感描述"),
            withCells(columnStatusRow(), "description", "系统当前敏感字段"),
            termGmvRow(), metricGmvRow());
        when(exporter.current(SUBJECT_ID)).thenReturn(projection(false, current));

        List<Row> uploaded = List.of(
            withCells(tableOrdersRow(), "description", "Excel 修改"),
            withCells(columnStatusRow(), "description", "Excel 改字段"),
            withCells(value003Row(), "synonyms", "Excel 改同义词"),
            withCells(termGmvRow(), "description", "Excel 改术语"),
            withCells(metricGmvRow(), "name", "Excel 改名"),
            newValueRow(3, "008"),
            newTermRow(3, "新术语"));
        byte[] bytes = workbook(baseline, uploaded);

        SemanticWorkbookImportService.Preview preview = service.preview(SUBJECT_ID, bytes, KEY);

        assertThat(preview.plan().changes())
            .extracting(Change::kind, Change::sheet, Change::field, Change::oldValue, Change::newValue)
            .containsExactly(
                tuple(ChangeKind.FIELD, Sheet.TERM, "description", "旧说明", "Excel 改术语"),
                tuple(ChangeKind.NEW_TERM, Sheet.TERM, null, null, null),
                tuple(ChangeKind.FIELD, Sheet.METRIC, "name", "旧名", "Excel 改名"));
        assertThat(preview.plan().skips()).hasSize(4).allSatisfy(skip -> {
            assertThat(skip.reason()).isEqualTo(Reason.NOT_PERMITTED);
            assertThat(skip.oldValue()).isNull();
            assertThat(skip.newValue()).isNull();
        });
        assertThat(preview.plan().skips())
            .extracting(Skip::sheet, Skip::rowNumber, Skip::naturalKey, Skip::field)
            .containsExactlyInAnyOrder(
                tuple(Sheet.TABLE, 2, "orders", "description"),
                tuple(Sheet.COLUMN, 2, "orders.status", "description"),
                tuple(Sheet.VALUE, 2, "orders.status=003", null),
                tuple(Sheet.VALUE, 3, "orders.status=008", null));
        String serialized = JsonUtils.toJson(preview.plan());
        assertThat(serialized).doesNotContain("系统当前敏感描述").doesNotContain("系统当前敏感字段");
        assertThat(preview.warnings()).isEmpty();
        SemanticWorkbookPreview rendered = new SemanticWorkbookPreviewAssembler()
            .toPreview(preview.previewToken(), preview.uploadedRows(), preview.plan(), preview.warnings());
        assertThat(rendered.rows()).filteredOn(row -> "NOT_PERMITTED".equals(row.reason()))
            .hasSize(4)
            .allSatisfy(row -> {
                assertThat(row.action()).isEqualTo("SKIP");
                assertThat(row.oldValue()).isNull();
                assertThat(row.newValue()).isNull();
            });
        verify(subjectTables, never()).findAll();
        verifyNoInteractions(writer);
    }

    @Test
    @DisplayName("Preview token is deterministic and binds the file, subject, datasource, visibility, owners and user")
    void previewTokenIsDeterministicAndBindsFileStateVisibilityOwnersAndUser() {
        List<Row> baseline = baselineRows();
        when(exporter.current(SUBJECT_ID)).thenReturn(projection(true, baseline));

        List<Row> uploaded = new ArrayList<>(baseline);
        uploaded.set(0, withCells(baseline.get(0), "description", "A"));
        uploaded.set(4, withCells(baseline.get(4), "description", "ET"));
        byte[] bytesA = workbook(baseline, uploaded);

        List<Row> uploadedB = new ArrayList<>(uploaded);
        uploadedB.set(0, withCells(baseline.get(0), "description", "B"));
        byte[] bytesB = workbook(baseline, uploadedB);

        String token = service.preview(SUBJECT_ID, bytesA, KEY).previewToken();
        assertThat(service.preview(SUBJECT_ID, bytesA, KEY).previewToken()).isEqualTo(token);
        assertThat(service.preview(SUBJECT_ID, bytesB, KEY).previewToken()).isNotEqualTo(token);

        when(exporter.current(SUBJECT_ID)).thenReturn(projection(false, baseline));
        assertThat(service.preview(SUBJECT_ID, bytesA, KEY).previewToken()).isNotEqualTo(token);
        when(exporter.current(SUBJECT_ID)).thenReturn(projection(true, baseline));

        subject.setCreatedBy("another-subject-owner");
        assertThat(service.preview(SUBJECT_ID, bytesA, KEY).previewToken()).isNotEqualTo(token);
        subject.setCreatedBy(SUBJECT_OWNER);

        dataSource.setCreatedBy("another-datasource-owner");
        assertThat(service.preview(SUBJECT_ID, bytesA, KEY).previewToken()).isNotEqualTo(token);
        dataSource.setCreatedBy(DATASOURCE_OWNER);

        User another = new User();
        another.setId("user-2");
        another.setName("bob");
        RequestContext.setUser(another);
        assertThat(service.preview(SUBJECT_ID, bytesA, KEY).previewToken()).isNotEqualTo(token);
        RequestContext.setUser(user);
        assertThat(service.preview(SUBJECT_ID, bytesA, KEY).previewToken()).isEqualTo(token);
    }

    @Test
    @DisplayName("Apply locks rows in fixed order, replans under lock, counts field changes and excludes metric requirements")
    void applyLocksRowsReplansAndWritesWithoutMetricRequirements() {
        List<Row> baseline = baselineRows();
        List<Row> currentRows = new ArrayList<>(baseline);
        currentRows.set(1, withCells(baseline.get(1), "description", "系统修改"));
        Projection current = projection(true, currentRows);
        when(exporter.current(SUBJECT_ID)).thenReturn(current);

        List<Row> uploaded = new ArrayList<>();
        uploaded.add(withCells(baseline.get(0), "description", "新描述", "aliases", "订单,单据"));
        uploaded.add(withCells(baseline.get(1), "description", "Excel 修改"));
        uploaded.add(withCells(baseline.get(2), "description", "新状态"));
        uploaded.add(withCells(baseline.get(3), "synonyms", "已支付,完成"));
        uploaded.add(withCells(baseline.get(4), "description", "新说明"));
        uploaded.add(withCells(baseline.get(5), "name", "新名"));
        uploaded.add(newValueRow(3, "007"));
        uploaded.add(newTermRow(3, "新术语"));
        uploaded.add(newMetricRow(3, "new_metric", "新指标"));
        byte[] bytes = workbook(baseline, uploaded);

        SemanticWorkbookImportService.Preview preview = service.preview(SUBJECT_ID, bytes, KEY);
        assertThat(preview.plan().skips()).singleElement()
            .satisfies(skip -> assertThat(skip.reason()).isEqualTo(Reason.CONFLICT));

        clearInvocations(transactionManager, exporter, entityManager, writer);
        SemanticWorkbookImportService.Applied applied =
            service.apply(SUBJECT_ID, bytes, preview.previewToken(), KEY, ACTOR);

        assertThat(applied.created()).isEqualTo(2);
        assertThat(applied.updated()).isEqualTo(6);
        assertThat(applied.skipped()).isEqualTo(1);
        assertThat(applied.indexSyncWarning()).isNull();

        ArgumentCaptor<Projection> currentCaptor = ArgumentCaptor.forClass(Projection.class);
        ArgumentCaptor<Plan> planCaptor = ArgumentCaptor.forClass(Plan.class);
        verify(writer).write(eq(SUBJECT_ID), currentCaptor.capture(), planCaptor.capture(), eq(ACTOR));
        assertThat(currentCaptor.getValue()).isEqualTo(current);
        Plan written = planCaptor.getValue();
        assertThat(written.changes()).noneMatch(change -> change.kind() == ChangeKind.METRIC_REQUIREMENT);
        assertThat(written.changes()).filteredOn(change -> change.kind() == ChangeKind.FIELD).hasSize(6);
        assertThat(written.changes()).filteredOn(change -> change.kind() == ChangeKind.NEW_VALUE).hasSize(1);
        assertThat(written.changes()).filteredOn(change -> change.kind() == ChangeKind.NEW_TERM).hasSize(1);
        assertThat(written.skips()).singleElement().satisfies(skip -> {
            assertThat(skip.sheet()).isEqualTo(Sheet.TABLE);
            assertThat(skip.rowId()).isEqualTo("t-pay");
            assertThat(skip.reason()).isEqualTo(Reason.CONFLICT);
        });

        InOrder order = inOrder(transactionManager, exporter, entityManager, writer);
        order.verify(transactionManager).getTransaction(any());
        order.verify(exporter).current(SUBJECT_ID);
        order.verify(entityManager).refresh(subject, LockModeType.PESSIMISTIC_WRITE);
        order.verify(entityManager).refresh(tableOrderPO, LockModeType.PESSIMISTIC_WRITE);
        order.verify(entityManager).refresh(columnStatusPO, LockModeType.PESSIMISTIC_WRITE);
        order.verify(entityManager).refresh(value003PO, LockModeType.PESSIMISTIC_WRITE);
        order.verify(entityManager).refresh(termGmvPO, LockModeType.PESSIMISTIC_WRITE);
        order.verify(entityManager).refresh(metricGmvPO, LockModeType.PESSIMISTIC_WRITE);
        order.verify(entityManager).clear();
        order.verify(exporter).current(SUBJECT_ID);
        order.verify(writer).write(eq(SUBJECT_ID), any(Projection.class), any(Plan.class), eq(ACTOR));
        order.verify(transactionManager).commit(any());
        verify(entityManager, times(6)).refresh(any(), eq(LockModeType.PESSIMISTIC_WRITE));
        verify(transactionManager, never()).rollback(any());
    }

    @Test
    @DisplayName("Apply rejects a stale preview with 409 and rolls back without writing")
    void applyRejectsStalePreviewWithConflict() {
        List<Row> baseline = baselineRows();
        when(exporter.current(SUBJECT_ID)).thenReturn(projection(true, baseline));
        List<Row> uploaded = new ArrayList<>(baseline);
        uploaded.set(0, withCells(baseline.get(0), "description", "新描述"));
        byte[] bytes = workbook(baseline, uploaded);

        SemanticWorkbookImportService.Preview preview = service.preview(SUBJECT_ID, bytes, KEY);
        List<Row> changed = new ArrayList<>(baseline);
        changed.set(0, withCells(baseline.get(0), "description", "系统修改"));
        when(exporter.current(SUBJECT_ID)).thenReturn(projection(true, changed));
        clearInvocations(transactionManager, exporter, entityManager, writer);

        assertThatThrownBy(() -> service.apply(SUBJECT_ID, bytes, preview.previewToken(), KEY, ACTOR))
            .isInstanceOfSatisfying(DatiException.class, error -> assertThat(error.getStatus()).isEqualTo(409));

        verifyNoInteractions(writer);
        verify(exporter, times(2)).current(SUBJECT_ID);
        verify(entityManager).clear();
        verify(entityManager, never()).refresh(any(), eq(LockModeType.PESSIMISTIC_WRITE));
        verify(transactionManager).rollback(any());
        verify(transactionManager, never()).commit(any());
    }

    @Test
    @DisplayName("Apply rechecks subject edit permission after taking locks")
    void applyReverifiesPermissionAfterLocks() {
        List<Row> baseline = baselineRows();
        when(exporter.current(SUBJECT_ID)).thenReturn(projection(true, baseline));
        List<Row> uploaded = new ArrayList<>(baseline);
        uploaded.set(0, withCells(baseline.get(0), "description", "新描述"));
        byte[] bytes = workbook(baseline, uploaded);
        SemanticWorkbookImportService.Preview preview = service.preview(SUBJECT_ID, bytes, KEY);

        clearInvocations(transactionManager, exporter, entityManager, writer, permissions);
        doNothing().doThrow(new DatiException(ErrorCode.PERMISSION_DENIED))
            .when(permissions).requireSubject(any(SubjectPO.class), eq(Permission.EDIT));

        assertThatThrownBy(() -> service.apply(SUBJECT_ID, bytes, preview.previewToken(), KEY, ACTOR))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED));

        verify(entityManager).refresh(tableOrderPO, LockModeType.PESSIMISTIC_WRITE);
        verify(entityManager).clear();
        verifyNoInteractions(writer);
        verify(transactionManager).rollback(any());
        verify(transactionManager, never()).commit(any());
    }

    @Test
    @DisplayName("Apply treats a missing locked row as a stale preview")
    void applyRejectsMissingLockedRowAsStalePreview() {
        List<Row> baseline = baselineRows();
        when(exporter.current(SUBJECT_ID)).thenReturn(projection(true, baseline));
        List<Row> uploaded = new ArrayList<>(baseline);
        uploaded.set(0, withCells(baseline.get(0), "description", "新描述"));
        byte[] bytes = workbook(baseline, uploaded);
        SemanticWorkbookImportService.Preview preview = service.preview(SUBJECT_ID, bytes, KEY);

        when(tableInfoDAO.findById("t-orders")).thenReturn(Optional.empty());
        clearInvocations(transactionManager, exporter, entityManager, writer);

        assertThatThrownBy(() -> service.apply(SUBJECT_ID, bytes, preview.previewToken(), KEY, ACTOR))
            .isInstanceOfSatisfying(DatiException.class, error -> assertThat(error.getStatus()).isEqualTo(409));

        verifyNoInteractions(writer);
        verify(entityManager, never()).refresh(any(), eq(LockModeType.PESSIMISTIC_WRITE));
        verify(transactionManager).rollback(any());
        verify(transactionManager, never()).commit(any());
    }

    @Test
    @DisplayName("Apply exposes the stable index sync warning code recorded by post-commit index updates")
    void applyCapturesStableIndexSyncWarning() {
        List<Row> baseline = baselineRows();
        when(exporter.current(SUBJECT_ID)).thenReturn(projection(true, baseline));
        List<Row> uploaded = new ArrayList<>(baseline);
        uploaded.set(0, withCells(baseline.get(0), "description", "新描述"));
        byte[] bytes = workbook(baseline, uploaded);
        SemanticWorkbookImportService.Preview preview = service.preview(SUBJECT_ID, bytes, KEY);

        clearInvocations(transactionManager, exporter, entityManager, writer);
        doAnswer(invocation -> {
            IndexSyncWarningContext.record(IndexSyncWarningContext.INDEX_SYNC_FAILED);
            return null;
        }).when(writer).write(any(), any(), any(), any());

        SemanticWorkbookImportService.Applied applied =
            service.apply(SUBJECT_ID, bytes, preview.previewToken(), KEY, ACTOR);

        assertThat(applied.created()).isZero();
        assertThat(applied.updated()).isEqualTo(1);
        assertThat(applied.skipped()).isZero();
        assertThat(applied.indexSyncWarning()).isEqualTo(IndexSyncWarningContext.INDEX_SYNC_FAILED);
        verify(transactionManager).commit(any());
        verify(transactionManager, never()).rollback(any());
    }

    @Test
    @DisplayName("Apply rolls back and propagates a writer failure")
    void applyRollsBackWhenWriterFails() {
        List<Row> baseline = baselineRows();
        when(exporter.current(SUBJECT_ID)).thenReturn(projection(true, baseline));
        List<Row> uploaded = new ArrayList<>(baseline);
        uploaded.set(0, withCells(baseline.get(0), "description", "新描述"));
        byte[] bytes = workbook(baseline, uploaded);
        SemanticWorkbookImportService.Preview preview = service.preview(SUBJECT_ID, bytes, KEY);

        clearInvocations(transactionManager, exporter, entityManager, writer);
        doThrow(new IllegalStateException("writer failed")).when(writer).write(any(), any(), any(), any());

        assertThatThrownBy(() -> service.apply(SUBJECT_ID, bytes, preview.previewToken(), KEY, ACTOR))
            .isInstanceOf(IllegalStateException.class).hasMessage("writer failed");

        verify(writer).write(eq(SUBJECT_ID), any(Projection.class), any(Plan.class), eq(ACTOR));
        verify(transactionManager).rollback(any());
        verify(transactionManager, never()).commit(any());
    }

    @Test
    @DisplayName("Apply writes only authorized changes, counts unauthorized attempts as skipped and locks only written rows")
    void applyWritesOnlyAuthorizedChangesAndCountsSkipped() {
        List<Row> baseline = List.of(
            tableOrdersRow(), columnStatusRow(), value003Row(), termGmvRow(), metricGmvRow());
        List<Row> current = List.of(
            withCells(tableOrdersRow(), "description", "系统当前敏感描述"),
            columnStatusRow(), termGmvRow(), metricGmvRow());
        when(exporter.current(SUBJECT_ID)).thenReturn(projection(false, current));

        List<Row> uploaded = List.of(
            withCells(tableOrdersRow(), "description", "Excel 修改"),
            columnStatusRow(),
            value003Row(),
            withCells(termGmvRow(), "description", "Excel 改术语"),
            metricGmvRow(),
            newValueRow(3, "008"));
        byte[] bytes = workbook(baseline, uploaded);
        SemanticWorkbookImportService.Preview preview = service.preview(SUBJECT_ID, bytes, KEY);
        clearInvocations(transactionManager, exporter, entityManager, writer);

        SemanticWorkbookImportService.Applied applied =
            service.apply(SUBJECT_ID, bytes, preview.previewToken(), KEY, ACTOR);

        assertThat(applied.created()).isZero();
        assertThat(applied.updated()).isEqualTo(1);
        assertThat(applied.skipped()).isEqualTo(3);
        assertThat(applied.indexSyncWarning()).isNull();
        ArgumentCaptor<Plan> planCaptor = ArgumentCaptor.forClass(Plan.class);
        verify(writer).write(eq(SUBJECT_ID), any(Projection.class), planCaptor.capture(), eq(ACTOR));
        Plan written = planCaptor.getValue();
        assertThat(written.changes()).singleElement().satisfies(change -> {
            assertThat(change.kind()).isEqualTo(ChangeKind.FIELD);
            assertThat(change.sheet()).isEqualTo(Sheet.TERM);
            assertThat(change.rowId()).isEqualTo("term-gmv");
            assertThat(change.field()).isEqualTo("description");
        });
        assertThat(written.skips()).hasSize(3).allSatisfy(skip -> {
            assertThat(skip.reason()).isEqualTo(Reason.NOT_PERMITTED);
            assertThat(skip.oldValue()).isNull();
            assertThat(skip.newValue()).isNull();
        });
        assertThat(JsonUtils.toJson(written)).doesNotContain("系统当前敏感描述");
        verify(entityManager).refresh(termGmvPO, LockModeType.PESSIMISTIC_WRITE);
        verify(entityManager, never()).refresh(eq(tableOrderPO), eq(LockModeType.PESSIMISTIC_WRITE));
        verify(entityManager, never()).refresh(eq(value003PO), eq(LockModeType.PESSIMISTIC_WRITE));
        verify(transactionManager).commit(any());
    }

    @Test
    @DisplayName("Apply never writes or counts new metric requirements")
    void applyNeverWritesOrCountsMetricRequirements() {
        when(exporter.current(SUBJECT_ID)).thenReturn(projection(true));
        byte[] bytes = workbook(List.of(), List.of(newMetricRow(2, "new_metric", "新指标")));

        SemanticWorkbookImportService.Preview preview = service.preview(SUBJECT_ID, bytes, KEY);
        assertThat(preview.plan().changes()).singleElement()
            .satisfies(change -> assertThat(change.kind()).isEqualTo(ChangeKind.METRIC_REQUIREMENT));

        clearInvocations(transactionManager, writer);
        SemanticWorkbookImportService.Applied applied =
            service.apply(SUBJECT_ID, bytes, preview.previewToken(), KEY, ACTOR);

        assertThat(applied.created()).isZero();
        assertThat(applied.updated()).isZero();
        assertThat(applied.skipped()).isZero();
        assertThat(applied.indexSyncWarning()).isNull();
        verifyNoInteractions(writer);
        verify(transactionManager).commit(any());
    }

    @Test
    @DisplayName("Re-importing after state catches up rejects the old token and becomes an empty no-op")
    void reimportAfterStateCatchesUpIsIdempotent() {
        List<Row> baseline = List.of(
            tableOrdersRow(), columnStatusRow(), value003Row(), termGmvRow(), metricGmvRow());
        Row edited = withCells(tableOrdersRow(), "description", "新描述");
        List<Row> editedRows = List.of(
            edited, columnStatusRow(), value003Row(), termGmvRow(), metricGmvRow());
        when(exporter.current(SUBJECT_ID)).thenReturn(projection(true, baseline));
        byte[] bytes = workbook(baseline, editedRows);

        SemanticWorkbookImportService.Preview first = service.preview(SUBJECT_ID, bytes, KEY);
        clearInvocations(transactionManager, exporter, entityManager, writer);
        SemanticWorkbookImportService.Applied applied =
            service.apply(SUBJECT_ID, bytes, first.previewToken(), KEY, ACTOR);
        assertThat(applied.created()).isZero();
        assertThat(applied.updated()).isEqualTo(1);
        assertThat(applied.skipped()).isZero();
        verify(writer, times(1)).write(eq(SUBJECT_ID), any(Projection.class), any(Plan.class), eq(ACTOR));

        when(exporter.current(SUBJECT_ID)).thenReturn(projection(true, editedRows));
        clearInvocations(transactionManager, exporter, entityManager, writer);
        assertThatThrownBy(() -> service.apply(SUBJECT_ID, bytes, first.previewToken(), KEY, ACTOR))
            .isInstanceOfSatisfying(DatiException.class, error -> assertThat(error.getStatus()).isEqualTo(409));
        verifyNoInteractions(writer);
        verify(transactionManager).rollback(any());

        SemanticWorkbookImportService.Preview second = service.preview(SUBJECT_ID, bytes, KEY);
        assertThat(second.previewToken()).isNotEqualTo(first.previewToken());
        assertThat(second.plan().changes()).isEmpty();
        assertThat(second.plan().skips()).isEmpty();
        assertThat(second.warnings()).isEmpty();
        clearInvocations(transactionManager, writer);
        SemanticWorkbookImportService.Applied noOp =
            service.apply(SUBJECT_ID, bytes, second.previewToken(), KEY, ACTOR);
        assertThat(noOp.created()).isZero();
        assertThat(noOp.updated()).isZero();
        assertThat(noOp.skipped()).isZero();
        verifyNoInteractions(writer);
        verify(transactionManager).commit(any());
        verify(transactionManager, never()).rollback(any());
    }

    @Test
    @DisplayName("Validation impact counts only enabled cases actually affected and stays bound to the token")
    void validationImpactExcludesDisabledCasesAndIsBoundToToken() {
        List<Row> baseline = baselineRows();
        when(exporter.current(SUBJECT_ID)).thenReturn(projection(true, baseline));
        List<Row> uploaded = new ArrayList<>(baseline);
        uploaded.set(5, withCells(baseline.get(5), "name", "新名"));
        byte[] bytes = workbook(baseline, uploaded);

        List<ValidationCasePO> cases = new ArrayList<>();
        when(validationCases.findBySubjectId(SUBJECT_ID)).thenAnswer(invocation -> List.copyOf(cases));
        ValidationCasePO disabled = validationCase("case-disabled", "metric-gmv", null,
            false, "EXECUTION_SUCCESS");
        cases.add(disabled);

        SemanticWorkbookImportService.Preview onlyDisabled = service.preview(SUBJECT_ID, bytes, KEY);
        assertThat(onlyDisabled.plan().changes()).singleElement()
            .satisfies(change -> assertThat(change.kind()).isEqualTo(ChangeKind.FIELD));
        assertThat(onlyDisabled.warnings()).isEmpty();
        String disabledToken = onlyDisabled.previewToken();

        disabled.setEnabled(true);
        SemanticWorkbookImportService.Preview enabled = service.preview(SUBJECT_ID, bytes, KEY);
        assertThat(enabled.warnings()).singleElement()
            .satisfies(warning -> assertThat(warning).contains("1 个校验用例"));
        assertThat(enabled.previewToken()).isNotEqualTo(disabledToken);

        LocaleContextHolder.setLocale(Locale.ENGLISH);
        SemanticWorkbookImportService.Preview english = service.preview(SUBJECT_ID, bytes, KEY);
        assertThat(english.previewToken()).isEqualTo(enabled.previewToken());
        assertThat(english.warnings()).singleElement()
            .satisfies(warning -> assertThat(warning).contains("1 validation case(s)"));
        LocaleContextHolder.setLocale(Locale.SIMPLIFIED_CHINESE);

        disabled.setEnabled(false);
        assertThat(service.preview(SUBJECT_ID, bytes, KEY).previewToken()).isEqualTo(disabledToken);

        cases.clear();
        cases.add(validationCase("case-disabled-direct", "metric-gmv", null, false, "EXECUTION_SUCCESS"));
        cases.add(validationCase("case-enabled-direct", "metric-gmv", null, true, "EXECUTION_SUCCESS"));
        cases.add(validationCase("case-enabled-reconcile", "metric-other", "metric-gmv", true,
            ValidationCaseService.METRIC_RECONCILIATION));
        cases.add(validationCase("case-enabled-ignored-baseline", "metric-other", "metric-gmv", true,
            "EXECUTION_SUCCESS"));
        cases.add(validationCase("case-disabled-reconcile", "metric-other", "metric-gmv", false,
            ValidationCaseService.METRIC_RECONCILIATION));
        SemanticWorkbookImportService.Preview semantic = service.preview(SUBJECT_ID, bytes, KEY);
        assertThat(semantic.warnings()).singleElement()
            .satisfies(warning -> assertThat(warning).contains("2 个校验用例"));

        cases.removeIf(item -> !item.getId().equals("case-enabled-direct"));
        SemanticWorkbookImportService.Preview beforeChange = service.preview(SUBJECT_ID, bytes, KEY);
        assertThat(beforeChange.warnings()).singleElement()
            .satisfies(warning -> assertThat(warning).contains("1 个校验用例"));
        String token = beforeChange.previewToken();
        cases.add(validationCase("case-newly-enabled", "metric-gmv", null, true, "EXECUTION_SUCCESS"));
        clearInvocations(transactionManager, exporter, entityManager, writer);

        assertThatThrownBy(() -> service.apply(SUBJECT_ID, bytes, token, KEY, ACTOR))
            .isInstanceOfSatisfying(DatiException.class, error -> assertThat(error.getStatus()).isEqualTo(409));
        verifyNoInteractions(writer);
        verify(transactionManager).rollback(any());
    }

    @Test
    @DisplayName("Shared subject impact scope is bound to the token and hidden names stay out of responses")
    void sharedSubjectImpactScopeIsBoundToTokenWithoutLeakingHiddenNames() {
        List<Row> baseline = baselineRows();
        when(exporter.current(SUBJECT_ID)).thenReturn(projection(true, baseline));
        List<Row> uploaded = new ArrayList<>(baseline);
        uploaded.set(0, withCells(baseline.get(0), "description", "新描述"));
        byte[] bytes = workbook(baseline, uploaded);

        List<SubjectTablePO> links = new ArrayList<>();
        links.add(subjectTable(SUBJECT_ID, "t-orders"));
        links.add(subjectTable("other-visible", "t-orders"));
        List<SubjectPO> others = new ArrayList<>();
        others.add(otherSubject("other-visible", "财务主题", "owner-v"));
        boolean[] hiddenVisible = {false};
        when(subjectTables.findAll()).thenAnswer(invocation -> List.copyOf(links));
        when(subjects.findAllById(any())).thenAnswer(invocation -> List.copyOf(others));
        when(permissions.can(any(), any(), any(), any(), any(), any())).thenAnswer(invocation -> {
            Object subjectId = invocation.getArgument(3);
            return "other-visible".equals(subjectId)
                || ("other-hidden".equals(subjectId) && hiddenVisible[0]);
        });

        SemanticWorkbookImportService.Preview visibleOnly = service.preview(SUBJECT_ID, bytes, KEY);
        assertThat(visibleOnly.warnings()).singleElement().satisfies(warning ->
            assertThat(warning).contains("财务主题").doesNotContain("保密主题"));
        String visibleToken = visibleOnly.previewToken();

        links.add(subjectTable("other-hidden", "t-orders"));
        others.add(otherSubject("other-hidden", "保密主题", "owner-h"));
        SemanticWorkbookImportService.Preview withHidden = service.preview(SUBJECT_ID, bytes, KEY);
        assertThat(withHidden.warnings()).singleElement().satisfies(warning ->
            assertThat(warning).contains("财务主题").contains("1 个无查看权限").doesNotContain("保密主题"));
        assertThat(withHidden.previewToken()).isNotEqualTo(visibleToken);

        LocaleContextHolder.setLocale(Locale.ENGLISH);
        SemanticWorkbookImportService.Preview english = service.preview(SUBJECT_ID, bytes, KEY);
        assertThat(english.previewToken()).isEqualTo(withHidden.previewToken());
        assertThat(english.warnings()).singleElement().satisfies(warning ->
            assertThat(warning).contains("财务主题").contains("without view access").doesNotContain("保密主题"));
        LocaleContextHolder.setLocale(Locale.SIMPLIFIED_CHINESE);

        hiddenVisible[0] = true;
        SemanticWorkbookImportService.Preview bothVisible = service.preview(SUBJECT_ID, bytes, KEY);
        assertThat(bothVisible.warnings()).singleElement().satisfies(warning ->
            assertThat(warning).contains("财务主题").contains("保密主题"));
        assertThat(bothVisible.previewToken()).isNotEqualTo(withHidden.previewToken());

        clearInvocations(transactionManager, exporter, entityManager, writer);
        assertThatThrownBy(() -> service.apply(SUBJECT_ID, bytes, visibleToken, KEY, ACTOR))
            .isInstanceOfSatisfying(DatiException.class, error -> assertThat(error.getStatus()).isEqualTo(409));
        verifyNoInteractions(writer);
        verify(transactionManager).rollback(any());
    }

    @Test
    @DisplayName("Previewing the same file again marks applied new values and terms UNCHANGED without writes")
    void reimportSameFileShowsAppliedNewRowsUnchangedThroughRealPreview() {
        List<Row> baseline = List.of(
            tableOrdersRow(), columnStatusRow(), value003Row(), termGmvRow(), metricGmvRow());
        when(exporter.current(SUBJECT_ID)).thenReturn(projection(true, baseline));
        List<Row> uploaded = new ArrayList<>(baseline);
        uploaded.add(newValueRow(3, "007"));
        uploaded.add(newTermRow(3, "新术语"));
        uploaded.add(newMetricRow(3, "new_metric", "新指标"));
        byte[] bytes = workbook(baseline, uploaded);

        SemanticWorkbookImportService.Preview first = service.preview(SUBJECT_ID, bytes, KEY);
        assertThat(first.plan().changes()).extracting(Change::kind)
            .containsExactly(ChangeKind.NEW_VALUE, ChangeKind.NEW_TERM, ChangeKind.METRIC_REQUIREMENT);
        assertThat(first.plan().skips()).isEmpty();
        clearInvocations(transactionManager, exporter, entityManager, writer);
        SemanticWorkbookImportService.Applied applied =
            service.apply(SUBJECT_ID, bytes, first.previewToken(), KEY, ACTOR);
        assertThat(applied.created()).isEqualTo(2);
        assertThat(applied.updated()).isZero();
        assertThat(applied.skipped()).isZero();
        verify(writer, times(1)).write(eq(SUBJECT_ID), any(Projection.class), any(Plan.class), eq(ACTOR));

        List<Row> appliedRows = new ArrayList<>(baseline);
        appliedRows.add(row(Sheet.VALUE, 3, "gen-value-007", "schema", "", "table", "orders",
            "column", "status", "value", "007", "synonyms", "七"));
        appliedRows.add(row(Sheet.TERM, 3, "gen-term-new", "name", "新术语", "description", "新术语说明",
            "aliases", "别名", "links", "orders.status"));
        when(exporter.current(SUBJECT_ID)).thenReturn(projection(true, appliedRows));
        clearInvocations(transactionManager, exporter, entityManager, writer);

        SemanticWorkbookImportService.Preview second = service.preview(SUBJECT_ID, bytes, KEY);
        assertThat(second.plan().changes()).extracting(Change::kind, Change::sheet)
            .containsExactly(tuple(ChangeKind.METRIC_REQUIREMENT, Sheet.METRIC));
        assertThat(second.plan().skips()).isEmpty();
        assertThat(second.warnings()).isEmpty();
        assertThat(second.previewToken()).isNotEqualTo(first.previewToken());
        SemanticWorkbookPreview rendered = new SemanticWorkbookPreviewAssembler()
            .toPreview(second.previewToken(), second.uploadedRows(), second.plan(), second.warnings());
        assertThat(rendered.rows()).filteredOn(item ->
                "VALUE".equals(item.sheet()) && item.rowNumber() == 3)
            .singleElement().satisfies(item -> assertThat(item.action()).isEqualTo("UNCHANGED"));
        assertThat(rendered.rows()).filteredOn(item ->
                "TERM".equals(item.sheet()) && item.rowNumber() == 3)
            .singleElement().satisfies(item -> assertThat(item.action()).isEqualTo("UNCHANGED"));
        assertThat(rendered.rows()).extracting(SemanticWorkbookPreview.RowPreview::action)
            .containsOnly("UNCHANGED");
        assertThat(rendered.newMetricRequests()).containsExactly(
            new SemanticWorkbookPreview.NewMetricRequest("new_metric", "新指标", "新指标需求"));

        clearInvocations(transactionManager, writer);
        SemanticWorkbookImportService.Applied secondApplied =
            service.apply(SUBJECT_ID, bytes, second.previewToken(), KEY, ACTOR);
        assertThat(secondApplied.created()).isZero();
        assertThat(secondApplied.updated()).isZero();
        assertThat(secondApplied.skipped()).isZero();
        assertThat(secondApplied.indexSyncWarning()).isNull();
        verifyNoInteractions(writer);
        verify(transactionManager).commit(any());
    }

    private void assertPreviewRejected(List<Row> rows, String metadata) {
        assertThatThrownBy(() -> service.preview(SUBJECT_ID, bytesWithMetadata(rows, metadata), KEY))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER));
    }

    private static List<Row> baselineRows() {
        return List.of(
            tableOrdersRow(),
            row(Sheet.TABLE, 3, "t-pay", "schema", "sales", "table", "payments",
                "description", "旧支付", "aliases", "收款"),
            columnStatusRow(),
            value003Row(),
            termGmvRow(),
            metricGmvRow());
    }

    private static Row tableOrdersRow() {
        return row(Sheet.TABLE, 2, "t-orders", "schema", "", "table", "orders",
            "description", "旧描述", "aliases", "订单");
    }

    private static Row columnStatusRow() {
        return row(Sheet.COLUMN, 2, "c-status", "schema", "", "table", "orders", "column", "status",
            "data_type", "varchar(8)", "description", "旧状态", "aliases", "状态", "extract_value_enabled", "true");
    }

    private static Row value003Row() {
        return row(Sheet.VALUE, 2, "v-003", "schema", "", "table", "orders", "column", "status",
            "value", "003", "synonyms", "已支付");
    }

    private static Row termGmvRow() {
        return row(Sheet.TERM, 2, "term-gmv", "name", "GMV", "description", "旧说明",
            "aliases", "销售额", "links", "orders.status");
    }

    private static Row metricGmvRow() {
        return row(Sheet.METRIC, 2, "metric-gmv", "code", "gmv", "name", "旧名", "description", "旧口径",
            "aliases", "销售额", "owner", "old", "grain", "day", "fact_table", "orders");
    }

    private static Row newValueRow(int rowNumber, String value) {
        return row(Sheet.VALUE, rowNumber, "", "schema", "", "table", "orders", "column", "status",
            "value", value, "synonyms", "七");
    }

    private static Row newTermRow(int rowNumber, String name) {
        return row(Sheet.TERM, rowNumber, "", "name", name, "description", "新术语说明",
            "aliases", "别名", "links", "orders.status");
    }

    private static Row newMetricRow(int rowNumber, String code, String name) {
        return row(Sheet.METRIC, rowNumber, "", "code", code, "name", name, "description", "新指标需求",
            "aliases", "", "owner", "", "grain", "", "fact_table", "");
    }

    private static Row row(Sheet sheet, int rowNumber, String rowId, String... pairs) {
        Map<String, String> cells = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2) {
            cells.put(pairs[index], pairs[index + 1]);
        }
        return new Row(sheet, rowNumber, rowId, cells);
    }

    private static Row withCells(Row row, String... overrides) {
        Map<String, String> cells = new LinkedHashMap<>(row.cells());
        for (int index = 0; index < overrides.length; index += 2) {
            cells.put(overrides[index], overrides[index + 1]);
        }
        return new Row(row.sheet(), row.rowNumber(), row.rowId(), cells);
    }

    private static Projection projection(boolean canEditDatasource, Row... rows) {
        return new Projection(DATASOURCE_ID, List.of(rows), canEditDatasource);
    }

    private static Projection projection(boolean canEditDatasource, List<Row> rows) {
        return new Projection(DATASOURCE_ID, rows, canEditDatasource);
    }

    private byte[] workbook(List<Row> baseline, List<Row> edited) {
        return bytesWithMetadata(edited, SemanticWorkbookBaseline.issue(SUBJECT_ID, DATASOURCE_ID, baseline, KEY));
    }

    private byte[] bytesWithMetadata(List<Row> rows, String metadata) {
        return codec.write(new SemanticWorkbook(rows, metadata));
    }

    private static String tamper(String metadata) {
        int separator = metadata.indexOf('.');
        String payload = metadata.substring(0, separator);
        int index = Math.min(5, payload.length() - 1);
        char replacement = payload.charAt(index) == 'A' ? 'B' : 'A';
        String changed = payload.substring(0, index) + replacement + payload.substring(index + 1);
        return changed + metadata.substring(separator);
    }

    private static SubjectTablePO subjectTable(String subjectId, String tableId) {
        SubjectTablePO link = new SubjectTablePO();
        link.setSubjectId(subjectId);
        link.setTableId(tableId);
        return link;
    }

    private static SubjectPO otherSubject(String id, String name, String owner) {
        SubjectPO other = new SubjectPO();
        other.setId(id);
        other.setName(name);
        other.setDatasourceId(DATASOURCE_ID);
        other.setCreatedBy(owner);
        return other;
    }

    private static ValidationCasePO validationCase(String id, String metricId, String baselineMetricId) {
        return validationCase(id, metricId, baselineMetricId, true, "EXECUTION_SUCCESS");
    }

    private static ValidationCasePO validationCase(String id, String metricId, String baselineMetricId,
                                                   boolean enabled, String assertionType) {
        ValidationCasePO item = new ValidationCasePO();
        item.setId(id);
        item.setMetricId(metricId);
        item.setBaselineMetricId(baselineMetricId);
        item.setEnabled(enabled);
        item.setAssertionType(assertionType);
        return item;
    }
}
