package com.dati.semantic.domain.service;

import com.dati.datasource.domain.model.ColumnInfo;
import com.dati.datasource.domain.model.TableInfo;
import com.dati.datasource.domain.service.ColumnService;
import com.dati.datasource.domain.service.ColumnValueService;
import com.dati.datasource.domain.service.TableService;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.ColumnValueDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.ColumnValuePO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.semantic.domain.TermRelationType;
import com.dati.semantic.domain.model.Metric;
import com.dati.semantic.domain.model.SemanticWorkbook.Row;
import com.dati.semantic.domain.model.SemanticWorkbook.Sheet;
import com.dati.semantic.domain.model.Term;
import com.dati.semantic.domain.service.SemanticWorkbookExportService.Projection;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.Change;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.ChangeKind;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.Plan;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.Reason;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.Skip;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SemanticWorkbookWriterTest {

    private static final String SUBJECT_ID = "subject-1";
    private static final String DATASOURCE_ID = "datasource-1";
    private static final String ACTOR = "user-1";

    @Mock
    private TableInfoDAO tableInfoDAO;
    @Mock
    private ColumnInfoDAO columnInfoDAO;
    @Mock
    private ColumnValueDAO columnValueDAO;
    @Mock
    private TableService tableService;
    @Mock
    private ColumnService columnService;
    @Mock
    private ColumnValueService columnValueService;
    @Mock
    private TermService termService;
    @Mock
    private MetricService metricService;

    @InjectMocks
    private SemanticWorkbookWriter writer;

    @Test
    void mergesFieldsPerObjectAndPreservesUnmodifiedStorageValues() {
        Projection projection = projection(true,
            row(Sheet.TABLE, 2, "t-orders", cells(
                "schema", "", "table", "orders", "description", "旧描述", "aliases", "订单")),
            row(Sheet.TABLE, 3, "t-pay", cells(
                "schema", "sales", "table", "payments", "description", "支付", "aliases", "收款")),
            row(Sheet.COLUMN, 2, "c-status", cells(
                "schema", "", "table", "orders", "column", "status", "data_type", "varchar(8)",
                "description", "旧状态", "aliases", "状态", "extract_value_enabled", "true")),
            row(Sheet.COLUMN, 3, "c-pay-status", cells(
                "schema", "sales", "table", "payments", "column", "status", "data_type", "varchar(8)",
                "description", "支付状态", "aliases", "", "extract_value_enabled", "true")),
            row(Sheet.VALUE, 2, "v-003", cells(
                "schema", "", "table", "orders", "column", "status", "value", "003", "synonyms", "已支付")),
            row(Sheet.VALUE, 3, "v-001", cells(
                "schema", "", "table", "orders", "column", "status", "value", "001", "synonyms", "待支付")),
            row(Sheet.TERM, 2, "term-gmv", cells(
                "name", "GMV", "description", "旧说明", "aliases", "销售额", "links", "orders.status")),
            row(Sheet.METRIC, 2, "metric-gmv", cells(
                "code", "gmv", "name", "旧名", "description", "旧口径", "aliases", "销售额",
                "owner", "old", "grain", "day", "fact_table", "orders"))
        );

        TableInfoPO table = new TableInfoPO();
        table.setId("t-orders");
        table.setDataSourceId(DATASOURCE_ID);
        table.setSchema("");
        table.setName("orders");
        table.setDescription("旧描述");
        table.setAliases(List.of("订单"));
        table.setTimeColumn("created_at");
        table.setTimeWindowRequired(true);
        table.setMaxRangeDays(31);
        table.setSqlBlocked(true);
        when(tableInfoDAO.findById("t-orders")).thenReturn(Optional.of(table));

        ColumnInfoPO column = new ColumnInfoPO();
        column.setId("c-status");
        column.setTableId("t-orders");
        column.setName("status");
        column.setColumnType("varchar(8)");
        column.setDescription("旧状态");
        column.setAliases(List.of("状态"));
        column.setExtractValueEnabled(true);
        when(columnInfoDAO.findById("c-status")).thenReturn(Optional.of(column));

        ColumnValuePO value003 = value("v-003", "c-status", "003", List.of("已支付"));
        ColumnValuePO value001 = value("v-001", "c-status", "001", List.of("待支付"));
        when(columnValueDAO.findById("v-003")).thenReturn(Optional.of(value003));
        when(columnValueDAO.findById("v-001")).thenReturn(Optional.of(value001));

        Plan plan = new Plan(List.of(
            field("t-orders", Sheet.TABLE, "旧描述", "新描述", "description"),
            field("t-orders", Sheet.TABLE, "订单", "单据,订单", "aliases"),
            field("t-orders", Sheet.TABLE, "created_at", "hacked", "time_column"),
            field("t-missing", Sheet.TABLE, "", "x", "description"),
            field("c-status", Sheet.COLUMN, "旧状态", "新状态", "description"),
            field("c-status", Sheet.COLUMN, "状态", "状态值", "aliases"),
            field("c-status", Sheet.COLUMN, "true", "false", "extract_value_enabled"),
            field("v-003", Sheet.VALUE, "已支付", "支付完成, 已付", "synonyms"),
            field("v-001", Sheet.VALUE, "待支付", "新待支付", "synonyms"),
            field("term-gmv", Sheet.TERM, "旧说明", "新说明", "description"),
            field("term-gmv", Sheet.TERM, "销售额", "成交额,销售额", "aliases"),
            field("term-gmv", Sheet.TERM, "orders.status", "orders.status,sales.payments.status", "links"),
            field("metric-missing", Sheet.METRIC, "旧名", "新名", "name"),
            field("metric-gmv", Sheet.METRIC, "旧名", "新名", "name"),
            field("metric-gmv", Sheet.METRIC, "旧口径", "新口径", "description"),
            field("metric-gmv", Sheet.METRIC, "old", "new-owner", "owner"),
            field("metric-gmv", Sheet.METRIC, "none", "drop table", "sql_template"),
            new Change(ChangeKind.METRIC_REQUIREMENT, Sheet.METRIC, 2, "", "new_metric",
                null, null, null, cells("code", "new_metric", "name", "新指标")),
            new Change(ChangeKind.FIELD, Sheet.TERM, 2, "", "GMV", "description", "x", "y", Map.of())
        ), List.of(new Skip(Sheet.TERM, 2, "term-gmv", "GMV", "description",
            Reason.CONFLICT, "old", "edited")));

        writer.write(SUBJECT_ID, projection, plan, ACTOR);

        ArgumentCaptor<TableInfo> tableCaptor = ArgumentCaptor.forClass(TableInfo.class);
        verify(tableService, times(1)).updateTable(eq(DATASOURCE_ID), eq("t-orders"), tableCaptor.capture());
        TableInfo updatedTable = tableCaptor.getValue();
        assertThat(updatedTable.getDescription()).isEqualTo("新描述");
        assertThat(updatedTable.getAliases()).containsExactly("单据", "订单");
        assertThat(updatedTable.getTimeColumn()).isEqualTo("created_at");
        assertThat(updatedTable.getTimeWindowRequired()).isTrue();
        assertThat(updatedTable.getMaxRangeDays()).isEqualTo(31);
        assertThat(updatedTable.getSqlBlocked()).isTrue();
        assertThat(updatedTable.getUpdatedBy()).isEqualTo(ACTOR);
        verify(tableInfoDAO, never()).findById("t-missing");

        ArgumentCaptor<ColumnInfo> columnCaptor = ArgumentCaptor.forClass(ColumnInfo.class);
        verify(columnService, times(1)).updateColumn(
            eq(DATASOURCE_ID), eq("t-orders"), eq("c-status"), columnCaptor.capture());
        ColumnInfo updatedColumn = columnCaptor.getValue();
        assertThat(updatedColumn.getDescription()).isEqualTo("新状态");
        assertThat(updatedColumn.getAliases()).containsExactly("状态值");
        assertThat(updatedColumn.getExtractValueEnabled()).isNull();
        assertThat(updatedColumn.getColumnType()).isNull();
        assertThat(updatedColumn.getUpdatedBy()).isEqualTo(ACTOR);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<ColumnValueService.ValueItem>> itemsCaptor = ArgumentCaptor.forClass(List.class);
        verify(columnValueService, times(1)).saveValues(
            eq(DATASOURCE_ID), eq("t-orders"), eq("c-status"), itemsCaptor.capture(), isNull());
        assertThat(itemsCaptor.getValue()).extracting(ColumnValueService.ValueItem::getId)
            .containsExactly("v-003", "v-001");
        assertThat(itemsCaptor.getValue()).extracting(ColumnValueService.ValueItem::getValue)
            .containsExactly("003", "001");
        assertThat(itemsCaptor.getValue()).extracting(ColumnValueService.ValueItem::getSynonyms)
            .containsExactly(List.of("支付完成", "已付"), List.of("新待支付"));

        ArgumentCaptor<Term> termCaptor = ArgumentCaptor.forClass(Term.class);
        verify(termService, times(1)).updateTerm(eq("term-gmv"), termCaptor.capture());
        Term updatedTerm = termCaptor.getValue();
        assertThat(updatedTerm.getDescription()).isEqualTo("新说明");
        assertThat(updatedTerm.getAliases()).containsExactly("成交额", "销售额");
        assertThat(updatedTerm.getName()).isNull();
        assertThat(updatedTerm.getRelations()).isNull();
        assertThat(updatedTerm.getUpdatedBy()).isEqualTo(ACTOR);
        verify(termService, times(1)).linkEntity(
            "term-gmv", TermRelationType.FIELD, "t-pay", "status");
        verify(termService, never()).linkEntity(
            "term-gmv", TermRelationType.FIELD, "t-orders", "status");

        ArgumentCaptor<Metric> metricCaptor = ArgumentCaptor.forClass(Metric.class);
        verify(metricService, times(1)).updateMetric(eq("metric-gmv"), metricCaptor.capture());
        Metric metric = metricCaptor.getValue();
        assertThat(metric.getName()).isEqualTo("新名");
        assertThat(metric.getDescription()).isEqualTo("新口径");
        assertThat(metric.getOwner()).isEqualTo("new-owner");
        assertThat(metric.getAliases()).isNull();
        assertThat(metric.getAllowedDimensions()).isNull();
        assertThat(metric.getDimensionMappings()).isNull();
        assertThat(metric.getParameters()).isNull();
        assertThat(metric.getTimeout()).isNull();
        assertThat(metric.getMaxRows()).isNull();
        assertThat(metric.getGrain()).isNull();
        assertThat(metric.getSqlTemplate()).isNull();
        assertThat(metric.getFactSchema()).isNull();
        assertThat(metric.getFactTableName()).isNull();
        assertThat(metric.getUpdatedBy()).isEqualTo(ACTOR);
        verify(metricService, never()).createMetric(anyString(), any());
    }

    @Test
    void batchesNewValuesByColumnAndCreatesTermsWithOnlyResolvedLinks() {
        Projection projection = projection(true,
            row(Sheet.TABLE, 2, "t-orders", cells(
                "schema", "", "table", "orders", "description", "", "aliases", "")),
            row(Sheet.TABLE, 3, "t-pay", cells(
                "schema", "sales", "table", "payments", "description", "", "aliases", "")),
            row(Sheet.COLUMN, 2, "c-status", cells(
                "schema", "", "table", "orders", "column", "status", "data_type", "varchar(8)",
                "description", "", "aliases", "", "extract_value_enabled", "true")),
            row(Sheet.COLUMN, 3, "c-pay-status", cells(
                "schema", "sales", "table", "payments", "column", "status", "data_type", "varchar(8)",
                "description", "", "aliases", "", "extract_value_enabled", "true"))
        );
        when(termService.createTerm(any(Term.class))).thenAnswer(invocation -> {
            Term input = invocation.getArgument(0);
            Term created = new Term();
            created.setId("new-" + input.getName());
            return created;
        });

        Plan plan = new Plan(List.of(
            newChange(ChangeKind.NEW_VALUE, Sheet.VALUE, "orders.status=007", cells(
                "schema", "", "table", "orders", "column", "status", "value", "007", "synonyms", "七, lucky")),
            newChange(ChangeKind.NEW_VALUE, Sheet.VALUE, "orders.status=008", cells(
                "table", "orders", "column", "status", "value", "008", "synonyms", "")),
            newChange(ChangeKind.NEW_VALUE, Sheet.VALUE, "sales.payments.status=009", cells(
                "schema", "sales", "table", "payments", "column", "status", "value", "009", "synonyms", "九")),
            newChange(ChangeKind.NEW_VALUE, Sheet.VALUE, "orders.missing=777", cells(
                "table", "orders", "column", "missing", "value", "777")),
            newChange(ChangeKind.NEW_TERM, Sheet.TERM, "GMV", cells(
                "name", "GMV", "description", "成交额", "aliases", "销售额,GMV",
                "links", ".orders.status,sales.payments.status,orders.missing")),
            newChange(ChangeKind.NEW_TERM, Sheet.TERM, "Order", cells(
                "name", "Order", "links", "orders"))
        ), List.of());

        writer.write(SUBJECT_ID, projection, plan, ACTOR);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<ColumnValueService.ValueItem>> itemsCaptor = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<String> columnIds = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> tableIds = ArgumentCaptor.forClass(String.class);
        verify(columnValueService, times(2)).saveValues(
            eq(DATASOURCE_ID), tableIds.capture(), columnIds.capture(), itemsCaptor.capture(), isNull());
        assertThat(tableIds.getAllValues()).containsExactly("t-orders", "t-pay");
        assertThat(columnIds.getAllValues()).containsExactly("c-status", "c-pay-status");
        List<List<ColumnValueService.ValueItem>> batches = itemsCaptor.getAllValues();
        assertThat(batches.get(0)).extracting(ColumnValueService.ValueItem::getId)
            .containsExactly(null, null);
        assertThat(batches.get(0)).extracting(ColumnValueService.ValueItem::getValue)
            .containsExactly("007", "008");
        assertThat(batches.get(0).get(0).getSynonyms()).containsExactly("七", "lucky");
        assertThat(batches.get(0).get(1).getSynonyms()).isEmpty();
        assertThat(batches.get(1)).singleElement()
            .satisfies(item -> {
                assertThat(item.getId()).isNull();
                assertThat(item.getValue()).isEqualTo("009");
                assertThat(item.getSynonyms()).containsExactly("九");
            });

        ArgumentCaptor<Term> termCaptor = ArgumentCaptor.forClass(Term.class);
        verify(termService, times(2)).createTerm(termCaptor.capture());
        assertThat(termCaptor.getAllValues()).extracting(Term::getSubjectId)
            .containsOnly(SUBJECT_ID);
        assertThat(termCaptor.getAllValues()).extracting(Term::getCreatedBy)
            .containsOnly(ACTOR);
        assertThat(termCaptor.getAllValues()).extracting(Term::getUpdatedBy)
            .containsOnly(ACTOR);
        assertThat(termCaptor.getAllValues().get(0).getName()).isEqualTo("GMV");
        assertThat(termCaptor.getAllValues().get(0).getAliases()).containsExactly("销售额", "GMV");
        verify(termService).linkEntity("new-GMV", TermRelationType.FIELD, "t-orders", "status");
        verify(termService).linkEntity("new-GMV", TermRelationType.FIELD, "t-pay", "status");
        verify(termService).linkEntity("new-Order", TermRelationType.TABLE, "t-orders", null);
        verify(termService, never()).linkEntity(anyString(), any(), anyString(), eq("missing"));
        verifyNoInteractions(metricService, tableService, columnService, tableInfoDAO, columnInfoDAO, columnValueDAO);
    }

    @Test
    void skipsDatasourceWritesWithoutEditButAppliesTermsAndMetrics() {
        Projection projection = projection(false,
            row(Sheet.TABLE, 2, "t-orders", cells(
                "schema", "", "table", "orders", "description", "旧描述", "aliases", "")),
            row(Sheet.TABLE, 3, "t-pay", cells(
                "schema", "sales", "table", "payments", "description", "", "aliases", "")),
            row(Sheet.COLUMN, 2, "c-status", cells(
                "schema", "", "table", "orders", "column", "status", "data_type", "varchar(8)",
                "description", "旧状态", "aliases", "", "extract_value_enabled", "true")),
            row(Sheet.COLUMN, 3, "c-pay-status", cells(
                "schema", "sales", "table", "payments", "column", "status", "data_type", "varchar(8)",
                "description", "", "aliases", "", "extract_value_enabled", "true")),
            row(Sheet.VALUE, 2, "v-003", cells(
                "schema", "", "table", "orders", "column", "status", "value", "003", "synonyms", "已支付")),
            row(Sheet.TERM, 2, "term-gmv", cells(
                "name", "GMV", "description", "旧说明", "aliases", "销售额", "links", "orders.status")),
            row(Sheet.METRIC, 2, "metric-gmv", cells(
                "code", "gmv", "name", "旧名", "description", "旧口径", "aliases", "销售额",
                "owner", "old", "grain", "day", "fact_table", "orders"))
        );
        when(termService.createTerm(any(Term.class))).thenAnswer(invocation -> {
            Term created = new Term();
            created.setId("new-term");
            return created;
        });

        Plan plan = new Plan(List.of(
            field("t-orders", Sheet.TABLE, "旧描述", "新描述", "description"),
            field("c-status", Sheet.COLUMN, "旧状态", "新状态", "description"),
            field("v-003", Sheet.VALUE, "已支付", "新同义词", "synonyms"),
            newChange(ChangeKind.NEW_VALUE, Sheet.VALUE, "orders.status=007", cells(
                "table", "orders", "column", "status", "value", "007")),
            field("term-gmv", Sheet.TERM, "旧说明", "新说明", "description"),
            field("term-gmv", Sheet.TERM, "销售额", "成交额", "aliases"),
            field("term-gmv", Sheet.TERM, "orders.status", "orders.status,sales.payments.status", "links"),
            newChange(ChangeKind.NEW_TERM, Sheet.TERM, "NewTerm", cells(
                "name", "NewTerm", "links", ".orders.status,sales.payments.status")),
            field("metric-gmv", Sheet.METRIC, "旧名", "新名", "name"),
            field("metric-gmv", Sheet.METRIC, "old", "owner-2", "owner")
        ), List.of());

        writer.write(SUBJECT_ID, projection, plan, ACTOR);

        verifyNoInteractions(tableInfoDAO, columnInfoDAO, columnValueDAO,
            tableService, columnService, columnValueService);
        ArgumentCaptor<Term> termCaptor = ArgumentCaptor.forClass(Term.class);
        verify(termService, times(1)).updateTerm(eq("term-gmv"), termCaptor.capture());
        assertThat(termCaptor.getValue().getDescription()).isEqualTo("新说明");
        assertThat(termCaptor.getValue().getAliases()).containsExactly("成交额");
        verify(termService, times(1)).createTerm(any(Term.class));
        verify(termService).linkEntity("term-gmv", TermRelationType.FIELD, "t-pay", "status");
        verify(termService, never()).linkEntity(eq("term-gmv"), any(), eq("t-orders"), eq("status"));
        verify(termService).linkEntity("new-term", TermRelationType.FIELD, "t-orders", "status");
        verify(termService).linkEntity("new-term", TermRelationType.FIELD, "t-pay", "status");
        ArgumentCaptor<Metric> metricCaptor = ArgumentCaptor.forClass(Metric.class);
        verify(metricService).updateMetric(eq("metric-gmv"), metricCaptor.capture());
        assertThat(metricCaptor.getValue().getName()).isEqualTo("新名");
        assertThat(metricCaptor.getValue().getOwner()).isEqualTo("owner-2");
        assertThat(metricCaptor.getValue().getAliases()).isNull();
        assertThat(metricCaptor.getValue().getTimeout()).isNull();
        assertThat(metricCaptor.getValue().getMaxRows()).isNull();
    }

    @Test
    void ignoresNonWhitelistedFieldsUnknownObjectsAndMetricRequirements() {
        Projection projection = projection(true,
            row(Sheet.TABLE, 2, "t-orders", cells(
                "schema", "", "table", "orders", "description", "旧描述", "aliases", "")),
            row(Sheet.COLUMN, 2, "c-status", cells(
                "schema", "", "table", "orders", "column", "status", "data_type", "varchar(8)",
                "description", "旧状态", "aliases", "", "extract_value_enabled", "true")),
            row(Sheet.VALUE, 2, "v-003", cells(
                "schema", "", "table", "orders", "column", "status", "value", "003", "synonyms", "已支付")),
            row(Sheet.TERM, 2, "term-gmv", cells(
                "name", "GMV", "description", "旧说明", "aliases", "", "links", "")),
            row(Sheet.METRIC, 2, "metric-gmv", cells(
                "code", "gmv", "name", "旧名", "description", "", "aliases", "",
                "owner", "", "grain", "day", "fact_table", "orders"))
        );

        Plan plan = new Plan(List.of(
            field("t-missing", Sheet.TABLE, "旧", "新", "description"),
            field("t-orders", Sheet.TABLE, "created_at", "hacked", "time_column"),
            field("c-missing", Sheet.COLUMN, "旧", "新", "description"),
            field("c-status", Sheet.COLUMN, "true", "false", "extract_value_enabled"),
            field("v-003", Sheet.VALUE, "003", "999", "value"),
            field("term-gmv", Sheet.TERM, "GMV", "HACK", "name"),
            field("metric-gmv", Sheet.METRIC, "day", "month", "grain"),
            newChange(ChangeKind.NEW_VALUE, Sheet.VALUE, "orders.status=", cells(
                "table", "orders", "column", "status", "value", "")),
            newChange(ChangeKind.NEW_TERM, Sheet.TERM, "", cells("name", "", "links", "orders")),
            newChange(ChangeKind.NEW_TERM, Sheet.METRIC, "GMV", cells("name", "GMV")),
            newChange(ChangeKind.METRIC_REQUIREMENT, Sheet.METRIC, "new_metric", cells(
                "code", "new_metric", "name", "新指标", "description", "需求"))
        ), List.of(new Skip(Sheet.VALUE, 2, "v-003", "orders.status=003", "synonyms",
            Reason.CONFLICT, "已支付", "冲突")));

        writer.write(SUBJECT_ID, projection, plan, ACTOR);

        verifyNoInteractions(tableInfoDAO, columnInfoDAO, columnValueDAO,
            tableService, columnService, columnValueService, termService, metricService);
    }

    private static Change field(String rowId, Sheet sheet, String oldValue, String newValue, String field) {
        return new Change(ChangeKind.FIELD, sheet, 2, rowId, rowId, field, oldValue, newValue, Map.of());
    }

    private static Change newChange(ChangeKind kind, Sheet sheet, String naturalKey, Map<String, String> cells) {
        return new Change(kind, sheet, 2, "", naturalKey, null, null, null, cells);
    }

    private static Projection projection(boolean canEditDatasource, Row... rows) {
        return new Projection(DATASOURCE_ID, List.of(rows), canEditDatasource);
    }

    private static Row row(Sheet sheet, int rowNumber, String rowId, Map<String, String> cells) {
        return new Row(sheet, rowNumber, rowId, cells);
    }

    private static ColumnValuePO value(String id, String columnId, String value, List<String> synonyms) {
        ColumnValuePO po = new ColumnValuePO();
        po.setId(id);
        po.setDataSourceId(DATASOURCE_ID);
        po.setTableId("t-orders");
        po.setColumnId(columnId);
        po.setValue(value);
        po.setSynonyms(synonyms);
        return po;
    }

    private static Map<String, String> cells(String... pairs) {
        Map<String, String> cells = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            cells.put(pairs[i], pairs[i + 1]);
        }
        return cells;
    }
}
