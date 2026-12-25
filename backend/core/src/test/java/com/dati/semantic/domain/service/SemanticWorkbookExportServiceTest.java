package com.dati.semantic.domain.service;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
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
import com.dati.permission.domain.service.AdminAuditService;
import com.dati.permission.domain.service.PermissionService;
import com.dati.permission.domain.service.RowPolicyService;
import com.dati.semantic.domain.TermRelationType;
import com.dati.semantic.domain.model.SemanticWorkbook;
import com.dati.semantic.domain.model.SemanticWorkbook.Row;
import com.dati.semantic.domain.model.SemanticWorkbook.Sheet;
import com.dati.semantic.domain.service.SemanticWorkbookExportService.Projection;
import com.dati.semantic.repository.dao.MetricDAO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.semantic.repository.dao.TermDAO;
import com.dati.semantic.repository.dao.TermRelationDAO;
import com.dati.semantic.repository.po.MetricPO;
import com.dati.semantic.repository.po.SubjectPO;
import com.dati.semantic.repository.po.SubjectTablePO;
import com.dati.semantic.repository.po.TermPO;
import com.dati.semantic.repository.po.TermRelationPO;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.SheetVisibility;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SemanticWorkbookExportServiceTest {

    private static final String SUBJECT_ID = "subject-1";
    private static final String DATASOURCE_ID = "datasource-1";
    private static final String USER_ID = "user-1";
    private static final String USER_NAME = "alice";
    private static final String OWNER_ID = "owner-1";
    private static final SecretKey KEY = new SecretKeySpec(
        "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8), "HmacSHA256");

    @Mock
    private DataSourceDAO dataSourceDAO;
    @Mock
    private TableInfoDAO tableInfoDAO;
    @Mock
    private ColumnInfoDAO columnInfoDAO;
    @Mock
    private ColumnValueDAO columnValueDAO;
    @Mock
    private SubjectDAO subjectDAO;
    @Mock
    private SubjectTableDAO subjectTableDAO;
    @Mock
    private TermDAO termDAO;
    @Mock
    private TermRelationDAO termRelationDAO;
    @Mock
    private MetricDAO metricDAO;
    @Mock
    private PermissionService permissionService;
    @Mock
    private RowPolicyService rowPolicyService;
    @Mock
    private AdminAuditService adminAuditService;
    @Mock
    private PlatformTransactionManager transactionManager;
    @Spy
    private SemanticWorkbookCodec codec = new SemanticWorkbookCodec();

    @InjectMocks
    private SemanticWorkbookExportService service;

    @BeforeEach
    void setUp() {
        User user = new User();
        user.setId(USER_ID);
        user.setName(USER_NAME);
        RequestContext.setUser(user);
    }

    @AfterEach
    void tearDown() {
        RequestContext.clear();
    }

    @Test
    void currentProjectsSubjectTablesAndAllowedFieldsDeterministically() {
        SubjectPO subject = subject();
        DataSourcePO dataSource = dataSource();
        when(subjectDAO.findById(SUBJECT_ID)).thenReturn(Optional.of(subject));
        when(dataSourceDAO.findById(DATASOURCE_ID)).thenReturn(Optional.of(dataSource));
        stubDatasourcePermissions(true, false);

        TableInfoPO orders = table("table-orders", null, "orders", "订单", List.of("单据"));
        TableInfoPO payments = table("table-payments", "sales", "payments", "支付", List.of("收款", "回款"));
        TableInfoPO other = table("table-other", "private", "secret", "不应出现", List.of());
        when(subjectTableDAO.findBySubjectId(SUBJECT_ID)).thenReturn(List.of(
            subjectTable("table-payments"), subjectTable("table-orders")));
        when(tableInfoDAO.findByDataSourceId(DATASOURCE_ID)).thenReturn(List.of(payments, other, orders));
        when(columnInfoDAO.findByTableIdIn(anyCollection())).thenReturn(List.of(
            column("col-amount", "table-payments", "amount", "decimal(18,2)", "金额", List.of(), false),
            column("col-status", "table-orders", "status", "varchar(8)", "状态", List.of("状态码"), false),
            column("col-order-id", "table-orders", "order_id", "varchar(32)", "订单号", List.of("单号", "ID"), true)
        ));
        when(columnValueDAO.findByDataSourceId(DATASOURCE_ID)).thenReturn(List.of(
            value("val-003", "table-orders", "col-status", "003", List.of("已支付", "完成")),
            value("val-pay", "table-payments", "col-amount", "100", List.of("支付")),
            value("val-001", "table-orders", "col-status", "001", List.of("待支付")),
            value("val-other", "table-other", "col-other", "999", List.of("不应出现"))
        ));
        when(rowPolicyService.hasEnabledPolicy(DATASOURCE_ID, null, "orders")).thenReturn(false);
        when(rowPolicyService.hasEnabledPolicy(DATASOURCE_ID, "sales", "payments")).thenReturn(false);

        TermPO termGmv = term("term-gmv", "GMV", "成交额术语", List.of("成交额", "销售额"));
        TermPO termOrder = term("term-order", "订单", "订单术语", List.of("订单"));
        when(termDAO.findBySubjectId(SUBJECT_ID)).thenReturn(List.of(termOrder, termGmv));
        when(termRelationDAO.findByTermIdIn(anyCollection())).thenReturn(List.of(
            relation("term-gmv", TermRelationType.TABLE, "table-other", null),
            relation("term-gmv", TermRelationType.TABLE, "table-payments", null),
            relation("term-gmv", TermRelationType.FIELD, "table-orders", "order_id"),
            relation("term-order", TermRelationType.TABLE, "table-orders", null)
        ));

        MetricPO metricGmv = metric("metric-gmv", "gmv", "成交额", "度量说明", List.of("销售额"),
            "finance", "month", "sales", "payments");
        MetricPO metricOrders = metric("metric-orders", "z_orders", "订单数", "单量说明", List.of("单量"),
            "data", "day", null, "orders");
        when(metricDAO.findBySubjectId(SUBJECT_ID)).thenReturn(List.of(metricOrders, metricGmv));

        Projection projection = service.current(SUBJECT_ID);

        assertThat(projection.datasourceId()).isEqualTo(DATASOURCE_ID);
        assertThat(projection.canEditDatasource()).isFalse();
        assertThat(projection.rows()).containsExactly(
            row(Sheet.TABLE, 2, "table-orders", cells(
                "schema", "", "table", "orders", "description", "订单", "aliases", "单据")),
            row(Sheet.TABLE, 3, "table-payments", cells(
                "schema", "sales", "table", "payments", "description", "支付", "aliases", "收款,回款")),
            row(Sheet.COLUMN, 2, "col-order-id", cells(
                "schema", "", "table", "orders", "column", "order_id", "data_type", "varchar(32)",
                "description", "订单号", "aliases", "单号,ID", "extract_value_enabled", "true")),
            row(Sheet.COLUMN, 3, "col-status", cells(
                "schema", "", "table", "orders", "column", "status", "data_type", "varchar(8)",
                "description", "状态", "aliases", "状态码", "extract_value_enabled", "false")),
            row(Sheet.COLUMN, 4, "col-amount", cells(
                "schema", "sales", "table", "payments", "column", "amount", "data_type", "decimal(18,2)",
                "description", "金额", "aliases", "", "extract_value_enabled", "false")),
            row(Sheet.VALUE, 2, "val-001", cells(
                "schema", "", "table", "orders", "column", "status", "value", "001", "synonyms", "待支付")),
            row(Sheet.VALUE, 3, "val-003", cells(
                "schema", "", "table", "orders", "column", "status", "value", "003", "synonyms", "已支付,完成")),
            row(Sheet.VALUE, 4, "val-pay", cells(
                "schema", "sales", "table", "payments", "column", "amount", "value", "100", "synonyms", "支付")),
            row(Sheet.TERM, 2, "term-gmv", cells(
                "name", "GMV", "description", "成交额术语", "aliases", "成交额,销售额",
                "links", "orders.order_id,sales.payments")),
            row(Sheet.TERM, 3, "term-order", cells(
                "name", "订单", "description", "订单术语", "aliases", "订单", "links", "orders")),
            row(Sheet.METRIC, 2, "metric-gmv", cells(
                "code", "gmv", "name", "成交额", "description", "度量说明", "aliases", "销售额",
                "owner", "finance", "grain", "month", "fact_table", "sales.payments")),
            row(Sheet.METRIC, 3, "metric-orders", cells(
                "code", "z_orders", "name", "订单数", "description", "单量说明", "aliases", "单量",
                "owner", "data", "grain", "day", "fact_table", "orders"))
        );

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<String>> tableIds = ArgumentCaptor.forClass(Collection.class);
        verify(columnInfoDAO).findByTableIdIn(tableIds.capture());
        assertThat(tableIds.getValue()).containsExactlyInAnyOrder("table-orders", "table-payments");
        verify(columnValueDAO, times(1)).findByDataSourceId(DATASOURCE_ID);
        verify(columnValueDAO, never()).findByColumnId(anyString());
        verify(columnInfoDAO, never()).findByTableId(anyString());
        verify(termDAO, times(1)).findBySubjectId(SUBJECT_ID);
        verify(termRelationDAO, times(1)).findByTermIdIn(anyCollection());
        verify(metricDAO, times(1)).findBySubjectId(SUBJECT_ID);
        verify(metricDAO, never()).findBySubjectId("subject-2");
    }

    @Test
    void currentWithoutDatasourceViewReturnsOnlyAllowedTermAndMetricFields() {
        SubjectPO subject = subject();
        DataSourcePO dataSource = dataSource();
        when(subjectDAO.findById(SUBJECT_ID)).thenReturn(Optional.of(subject));
        when(dataSourceDAO.findById(DATASOURCE_ID)).thenReturn(Optional.of(dataSource));
        stubDatasourcePermissions(false, false);

        TermPO term = term("term-gmv", "GMV", "成交额术语", List.of("销售额"));
        when(termDAO.findBySubjectId(SUBJECT_ID)).thenReturn(List.of(term));
        MetricPO metric = metric("metric-gmv", "gmv", "成交额", "度量说明", List.of("GMV"),
            "data", "day", "sales", "payments");
        when(metricDAO.findBySubjectId(SUBJECT_ID)).thenReturn(List.of(metric));

        Projection projection = service.current(SUBJECT_ID);

        assertThat(projection.canEditDatasource()).isFalse();
        assertThat(projection.rows()).containsExactly(
            row(Sheet.TERM, 2, "term-gmv", cells(
                "name", "GMV", "description", "成交额术语", "aliases", "销售额", "links", "")),
            row(Sheet.METRIC, 2, "metric-gmv", cells(
                "code", "gmv", "name", "成交额", "description", "度量说明", "aliases", "GMV",
                "owner", "data", "grain", "day", "fact_table", ""))
        );
        verifyNoInteractions(tableInfoDAO, columnInfoDAO, columnValueDAO, subjectTableDAO,
            termRelationDAO, rowPolicyService);
    }

    @Test
    void currentHidesPolicyProtectedValuesWithoutDatasourceEdit() {
        stubPolicyScenario(false);
        stubPolicyProtection();

        Projection projection = service.current(SUBJECT_ID);

        assertThat(projection.canEditDatasource()).isFalse();
        assertThat(projection.rows()).filteredOn(row -> row.sheet() == Sheet.VALUE)
            .extracting(Row::rowId).containsExactly("val-003");
        assertThat(projection.rows()).filteredOn(row -> row.sheet() == Sheet.TABLE)
            .extracting(Row::rowId).containsExactly("table-orders", "table-payments");
        assertThat(projection.rows()).filteredOn(row -> row.sheet() == Sheet.COLUMN)
            .extracting(Row::rowId).containsExactly("col-order-status", "col-pay-status");
    }

    @Test
    void currentOmitsPolicyProtectedValuesForDatasourceEditors() {
        stubPolicyScenario(true);
        stubPolicyProtection();

        Projection projection = service.current(SUBJECT_ID);

        assertThat(projection.canEditDatasource()).isTrue();
        assertThat(projection.rows()).filteredOn(row -> row.sheet() == Sheet.VALUE)
            .extracting(Row::rowId).containsExactly("val-003");
        verify(rowPolicyService).hasEnabledPolicy(DATASOURCE_ID, null, "orders");
        verify(rowPolicyService).hasEnabledPolicy(DATASOURCE_ID, "sales", "payments");
    }

    @Test
    void exportOmitsPolicyProtectedValuesForDatasourceEditors() throws Exception {
        SubjectPO subject = subject();
        DataSourcePO dataSource = dataSource();
        when(subjectDAO.findById(SUBJECT_ID)).thenReturn(Optional.of(subject));
        when(dataSourceDAO.findById(DATASOURCE_ID)).thenReturn(Optional.of(dataSource));
        stubDatasourceEdit(true);
        stubPolicyTables();
        stubPolicyProtection();

        byte[] bytes = service.export(SUBJECT_ID, KEY);

        SemanticWorkbook decoded = codec.read(bytes);
        assertThat(decoded.rows()).filteredOn(row -> row.sheet() == Sheet.VALUE)
            .extracting(Row::rowId).containsExactly("val-003");
        assertThat(decoded.rows()).flatExtracting(row -> row.cells().values())
            .allSatisfy(text -> assertThat(text).doesNotContain("999", "隐藏"));
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            assertThat(workbook.getSheet("3_字段码值").getLastRowNum()).isEqualTo(1);
        }
    }

    @Test
    void exportWritesPoiWorkbookWithOnlyAuthorizedRowsAndSignedBaseline() throws Exception {
        SubjectPO subject = subject();
        DataSourcePO dataSource = dataSource();
        when(subjectDAO.findById(SUBJECT_ID)).thenReturn(Optional.of(subject));
        when(dataSourceDAO.findById(DATASOURCE_ID)).thenReturn(Optional.of(dataSource));
        stubDatasourceEdit(false);

        TableInfoPO orders = table("table-orders", null, "orders", "订单", List.of("单据"));
        TableInfoPO payments = table("table-payments", "sales", "payments", "支付", List.of("收款"));
        TableInfoPO other = table("table-other", "private", "secret", "不应出现", List.of());
        when(subjectTableDAO.findBySubjectId(SUBJECT_ID)).thenReturn(List.of(
            subjectTable("table-orders"), subjectTable("table-payments")));
        when(tableInfoDAO.findByDataSourceId(DATASOURCE_ID)).thenReturn(List.of(payments, orders, other));
        when(columnInfoDAO.findByTableIdIn(anyCollection())).thenReturn(List.of(
            column("col-pay-status", "table-payments", "status", "varchar(8)", "支付状态", List.of(), true),
            column("col-order-status", "table-orders", "status", "varchar(8)", "订单状态", List.of("状态码"), true)
        ));
        when(columnValueDAO.findByDataSourceId(DATASOURCE_ID)).thenReturn(List.of(
            value("val-hidden", "table-payments", "col-pay-status", "999", List.of("不应导出")),
            value("val-003", "table-orders", "col-order-status", "003", List.of("已支付", "完成")),
            value("val-other", "table-other", "col-other", "777", List.of("不应出现"))
        ));
        when(rowPolicyService.hasEnabledPolicy(DATASOURCE_ID, null, "orders")).thenReturn(false);
        when(rowPolicyService.hasEnabledPolicy(DATASOURCE_ID, "sales", "payments")).thenReturn(true);
        when(termDAO.findBySubjectId(SUBJECT_ID)).thenReturn(List.of(
            term("term-gmv", "GMV", "成交额术语", List.of("销售额"))));
        when(termRelationDAO.findByTermIdIn(anyCollection())).thenReturn(List.of(
            relation("term-gmv", TermRelationType.FIELD, "table-orders", "status"),
            relation("term-gmv", TermRelationType.TABLE, "table-payments", null),
            relation("term-gmv", TermRelationType.TABLE, "table-other", null)
        ));
        when(metricDAO.findBySubjectId(SUBJECT_ID)).thenReturn(List.of(
            metric("metric-gmv", "gmv", "成交额", "度量说明", List.of("销售额"),
                "data", "day", "sales", "payments")));

        byte[] bytes = service.export(SUBJECT_ID, KEY);

        verify(permissionService).requireSubject(subject, Permission.VIEW);
        verify(permissionService).requireDataSource(dataSource, Permission.VIEW);

        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            assertThat(workbook.getNumberOfSheets()).isEqualTo(7);
            assertThat(workbook.getSheetVisibility(6)).isEqualTo(SheetVisibility.VERY_HIDDEN);
            XSSFSheet valueSheet = workbook.getSheet("3_字段码值");
            assertThat(valueSheet.getLastRowNum()).isEqualTo(1);
            assertThat(valueSheet.getRow(1).getCell(3).getCellType()).isEqualTo(CellType.STRING);
            assertThat(valueSheet.getRow(1).getCell(3).getStringCellValue()).isEqualTo("003");
            assertThat(valueSheet.getRow(1).getCell(3).getCellStyle().getDataFormatString()).isEqualTo("@");
            assertThat(valueSheet.getColumnStyle(3).getDataFormatString()).isEqualTo("@");
            assertThat(workbook.getSheet("5_业务指标").getRow(1).getCell(0).getStringCellValue())
                .isEqualTo("gmv");
            assertThat(valueSheet.getPaneInformation()).isNotNull();
            assertThat(valueSheet.getCTWorksheet().getAutoFilter()).isNotNull();
        }

        SemanticWorkbook decoded = codec.read(bytes);
        assertThat(decoded.rows()).extracting(Row::rowId).containsExactly(
            "table-orders", "table-payments",
            "col-order-status", "col-pay-status",
            "val-003", "term-gmv", "metric-gmv");
        assertThat(decoded.rows()).filteredOn(row -> row.rowId().equals("val-003")).singleElement()
            .satisfies(row -> assertThat(row).isEqualTo(row(Sheet.VALUE, 2, "val-003", cells(
                "schema", "", "table", "orders", "column", "status", "value", "003",
                "synonyms", "已支付,完成"))));
        assertThat(decoded.rows()).filteredOn(row -> row.rowId().equals("term-gmv")).singleElement()
            .satisfies(row -> assertThat(row.cells().get("links")).isEqualTo("orders.status,sales.payments"));
        assertThat(decoded.rows()).filteredOn(row -> row.rowId().equals("metric-gmv")).singleElement()
            .satisfies(row -> assertThat(row.cells().get("fact_table")).isEqualTo("sales.payments"));
        assertThat(decoded.rows()).flatExtracting(row -> row.cells().values())
            .allSatisfy(text -> assertThat(text)
                .doesNotContain("999", "777", "secret_sql", "secret_measure",
                    "jdbc:mysql://secret", "db-secret-value"));

        SemanticWorkbookBaseline.Baseline baseline = SemanticWorkbookBaseline.verify(
            decoded, SUBJECT_ID, DATASOURCE_ID, KEY);
        assertThat(baseline.rows()).hasSize(decoded.rows().size());
        assertThat(baseline.rows()).extracting(SemanticWorkbookBaseline.RowBaseline::rowId)
            .containsExactlyElementsOf(decoded.rows().stream().map(Row::rowId).toList())
            .doesNotContain("val-hidden", "val-other");
        for (SemanticWorkbookBaseline.RowBaseline baselineRow : baseline.rows()) {
            assertThat(baselineRow.cells().keySet())
                .isSubsetOf(SemanticWorkbookBaseline.allowedFields(baselineRow.sheet()));
        }
    }

    @Test
    void exportRequiresSubjectView() {
        SubjectPO subject = subject();
        when(subjectDAO.findById(SUBJECT_ID)).thenReturn(Optional.of(subject));
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED))
            .when(permissionService).requireSubject(subject, Permission.VIEW);

        assertPermissionDenied(() -> service.export(SUBJECT_ID, KEY));

        verifyNoInteractions(dataSourceDAO, tableInfoDAO, columnInfoDAO, columnValueDAO,
            subjectTableDAO, termDAO, termRelationDAO, metricDAO, rowPolicyService, codec);
    }

    @Test
    void exportRequiresDatasourceView() {
        SubjectPO subject = subject();
        DataSourcePO dataSource = dataSource();
        when(subjectDAO.findById(SUBJECT_ID)).thenReturn(Optional.of(subject));
        when(dataSourceDAO.findById(DATASOURCE_ID)).thenReturn(Optional.of(dataSource));
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED))
            .when(permissionService).requireDataSource(dataSource, Permission.VIEW);

        assertPermissionDenied(() -> service.export(SUBJECT_ID, KEY));

        verifyNoInteractions(tableInfoDAO, columnInfoDAO, columnValueDAO,
            subjectTableDAO, termDAO, termRelationDAO, metricDAO, rowPolicyService, codec);
    }

    @Test
    void currentRequiresSubjectView() {
        SubjectPO subject = subject();
        when(subjectDAO.findById(SUBJECT_ID)).thenReturn(Optional.of(subject));
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED))
            .when(permissionService).requireSubject(subject, Permission.VIEW);

        assertPermissionDenied(() -> service.current(SUBJECT_ID));

        verifyNoInteractions(dataSourceDAO, tableInfoDAO, columnInfoDAO, columnValueDAO,
            subjectTableDAO, termDAO, termRelationDAO, metricDAO, rowPolicyService);
    }

    private void stubPolicyScenario(boolean canEditDatasource) {
        SubjectPO subject = subject();
        DataSourcePO dataSource = dataSource();
        when(subjectDAO.findById(SUBJECT_ID)).thenReturn(Optional.of(subject));
        when(dataSourceDAO.findById(DATASOURCE_ID)).thenReturn(Optional.of(dataSource));
        stubDatasourcePermissions(true, canEditDatasource);
        stubPolicyTables();
    }

    private void stubPolicyTables() {
        when(subjectTableDAO.findBySubjectId(SUBJECT_ID)).thenReturn(List.of(
            subjectTable("table-orders"), subjectTable("table-payments")));
        when(tableInfoDAO.findByDataSourceId(DATASOURCE_ID)).thenReturn(List.of(
            table("table-payments", "sales", "payments", "支付", List.of()),
            table("table-orders", null, "orders", "订单", List.of())
        ));
        when(columnInfoDAO.findByTableIdIn(anyCollection())).thenReturn(List.of(
            column("col-pay-status", "table-payments", "status", "varchar(8)", "支付状态", List.of(), false),
            column("col-order-status", "table-orders", "status", "varchar(8)", "订单状态", List.of(), false)
        ));
        when(columnValueDAO.findByDataSourceId(DATASOURCE_ID)).thenReturn(List.of(
            value("val-hidden", "table-payments", "col-pay-status", "999", List.of("隐藏")),
            value("val-003", "table-orders", "col-order-status", "003", List.of("已支付"))
        ));
        when(termDAO.findBySubjectId(SUBJECT_ID)).thenReturn(List.of());
        when(metricDAO.findBySubjectId(SUBJECT_ID)).thenReturn(List.of());
    }

    private void stubPolicyProtection() {
        when(rowPolicyService.hasEnabledPolicy(DATASOURCE_ID, null, "orders")).thenReturn(false);
        when(rowPolicyService.hasEnabledPolicy(DATASOURCE_ID, "sales", "payments")).thenReturn(true);
    }

    private void stubDatasourcePermissions(boolean canView, boolean canEdit) {
        when(permissionService.can(any(User.class), eq(ResourceType.DATA_SOURCE), eq(DATASOURCE_ID),
            eq(Permission.VIEW), eq(OWNER_ID))).thenReturn(canView);
        if (canView) {
            when(permissionService.can(any(User.class), eq(ResourceType.DATA_SOURCE), eq(DATASOURCE_ID),
                eq(Permission.EDIT), eq(OWNER_ID))).thenReturn(canEdit);
        }
    }

    private void stubDatasourceEdit(boolean canEdit) {
        when(permissionService.can(any(User.class), eq(ResourceType.DATA_SOURCE), eq(DATASOURCE_ID),
            eq(Permission.EDIT), eq(OWNER_ID))).thenReturn(canEdit);
    }

    private static void assertPermissionDenied(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call)
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED));
    }

    private static SubjectPO subject() {
        SubjectPO subject = new SubjectPO();
        subject.setId(SUBJECT_ID);
        subject.setDatasourceId(DATASOURCE_ID);
        subject.setName("销售主题");
        subject.setDescription("主题说明");
        subject.setAliases(List.of("销售"));
        return subject;
    }

    private static DataSourcePO dataSource() {
        DataSourcePO dataSource = new DataSourcePO();
        dataSource.setId(DATASOURCE_ID);
        dataSource.setName("业务库");
        dataSource.setDescription("数据源");
        dataSource.setCreatedBy(OWNER_ID);
        dataSource.setJdbcUrl("jdbc:mysql://secret-host/db");
        dataSource.setEncryptedPassword("db-secret-value");
        return dataSource;
    }

    private static SubjectTablePO subjectTable(String tableId) {
        SubjectTablePO link = new SubjectTablePO();
        link.setId("subject-table-" + tableId);
        link.setSubjectId(SUBJECT_ID);
        link.setTableId(tableId);
        return link;
    }

    private static TableInfoPO table(String id, String schema, String name, String description,
                                     List<String> aliases) {
        TableInfoPO table = new TableInfoPO();
        table.setId(id);
        table.setDataSourceId(DATASOURCE_ID);
        table.setSchema(schema);
        table.setName(name);
        table.setDescription(description);
        table.setAliases(aliases);
        return table;
    }

    private static ColumnInfoPO column(String id, String tableId, String name, String type,
                                       String description, List<String> aliases, boolean extract) {
        ColumnInfoPO column = new ColumnInfoPO();
        column.setId(id);
        column.setTableId(tableId);
        column.setName(name);
        column.setColumnType(type);
        column.setDescription(description);
        column.setAliases(aliases);
        column.setExtractValueEnabled(extract);
        return column;
    }

    private static ColumnValuePO value(String id, String tableId, String columnId, String value,
                                       List<String> synonyms) {
        ColumnValuePO columnValue = new ColumnValuePO();
        columnValue.setId(id);
        columnValue.setDataSourceId(DATASOURCE_ID);
        columnValue.setTableId(tableId);
        columnValue.setColumnId(columnId);
        columnValue.setValue(value);
        columnValue.setSynonyms(synonyms);
        return columnValue;
    }

    private static TermPO term(String id, String name, String description, List<String> aliases) {
        TermPO term = new TermPO();
        term.setId(id);
        term.setSubjectId(SUBJECT_ID);
        term.setName(name);
        term.setDescription(description);
        term.setAliases(aliases);
        return term;
    }

    private static TermRelationPO relation(String termId, TermRelationType type, String tableId, String field) {
        TermRelationPO relation = new TermRelationPO();
        relation.setId("relation-" + termId + "-" + tableId + "-" + field);
        relation.setTermId(termId);
        relation.setEntityType(type);
        relation.setTableId(tableId);
        relation.setFieldName(field);
        return relation;
    }

    private static MetricPO metric(String id, String code, String name, String description, List<String> aliases,
                                   String owner, String grain, String factSchema, String factTable) {
        MetricPO metric = new MetricPO();
        metric.setId(id);
        metric.setSubjectId(SUBJECT_ID);
        metric.setDataSourceId(DATASOURCE_ID);
        metric.setCode(code);
        metric.setName(name);
        metric.setDescription(description);
        metric.setAliases(aliases);
        metric.setOwner(owner);
        metric.setGrain(grain);
        metric.setFactSchema(factSchema);
        metric.setFactTableName(factTable);
        metric.setSqlTemplate("select secret_sql from secret");
        metric.setMeasureExpression("SUM(secret_measure)");
        metric.setAllowedDimensions(List.of("secret_dimension"));
        return metric;
    }

    private static Row row(Sheet sheet, int rowNumber, String rowId, Map<String, String> cells) {
        return new Row(sheet, rowNumber, rowId, cells);
    }

    private static Map<String, String> cells(String... pairs) {
        Map<String, String> cells = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            cells.put(pairs[i], pairs[i + 1]);
        }
        return cells;
    }
}
