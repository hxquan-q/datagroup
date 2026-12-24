package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.datasource.domain.model.ColumnInfo;
import com.dati.datasource.domain.service.ColumnService;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.semantic.domain.service.SemanticAssistantService.DictionaryPreview;
import com.dati.semantic.domain.service.SemanticAssistantService.DraftItem;
import com.dati.semantic.domain.service.SemanticAssistantService.UnmatchedRow;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.semantic.repository.po.SubjectTablePO;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("SemanticAssistantService tests")
class SemanticAssistantServiceTest {

    private SubjectTableDAO subjectTableDAO;
    private TableInfoDAO tableInfoDAO;
    private ColumnInfoDAO columnInfoDAO;
    private ColumnService columnService;
    private AssistantLlmClient llmClient;
    private PermissionService permissionService;
    private SemanticAssistantService service;

    @BeforeEach
    void setUp() {
        subjectTableDAO = mock(SubjectTableDAO.class);
        tableInfoDAO = mock(TableInfoDAO.class);
        columnInfoDAO = mock(ColumnInfoDAO.class);
        columnService = mock(ColumnService.class);
        llmClient = mock(AssistantLlmClient.class);
        permissionService = mock(PermissionService.class);
        service = new SemanticAssistantService(subjectTableDAO, tableInfoDAO, columnInfoDAO,
            columnService, new AssistantDictionaryParser(), llmClient, permissionService);
    }

    private void seedScope() {
        SubjectTablePO link = new SubjectTablePO();
        link.setTableId("t1");
        when(subjectTableDAO.findBySubjectId("s1")).thenReturn(List.of(link));
        TableInfoPO table = new TableInfoPO();
        table.setId("t1");
        table.setName("mes_inspection");
        table.setDataSourceId("ds1");
        when(tableInfoDAO.findById("t1")).thenReturn(Optional.of(table));
        ColumnInfoPO column = new ColumnInfoPO();
        column.setId("c1");
        column.setName("result");
        column.setColumnType("varchar");
        column.setAliases(List.of());
        when(columnInfoDAO.findByTableId("t1")).thenReturn(List.of(column));
    }

    private byte[] xlsx(String[][] rows) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            Sheet sheet = wb.createSheet("dict");
            Row header = sheet.createRow(0);
            String[] heads = {"table_name", "column_name", "business_name", "description", "aliases"};
            for (int i = 0; i < heads.length; i++) {
                header.createCell(i).setCellValue(heads[i]);
            }
            for (int r = 0; r < rows.length; r++) {
                Row row = sheet.createRow(r + 1);
                for (int c = 0; c < rows[r].length; c++) {
                    row.createCell(c).setCellValue(rows[r][c]);
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            return out.toByteArray();
        }
    }

    @Test
    void previewPreservesDisplayedNumericDictionaryValues() throws Exception {
        seedScope();
        byte[] dictionary;
        try (var wb = new XSSFWorkbook(); var out = new ByteArrayOutputStream()) {
            var sheet = wb.createSheet("dict");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("table_name");
            header.createCell(1).setCellValue("column_name");
            header.createCell(2).setCellValue("description");
            header.createCell(3).setCellValue("aliases");
            header.createCell(4).setCellValue(2026);
            var row = sheet.createRow(1);
            row.createCell(0).setCellValue("mes_inspection");
            row.createCell(1).setCellValue("result");
            row.createCell(2).setCellValue(2.75);
            var code = row.createCell(3);
            code.setCellValue(7);
            var style = wb.createCellStyle();
            style.setDataFormat(wb.createDataFormat().getFormat("0000"));
            code.setCellStyle(style);
            wb.write(out);
            dictionary = out.toByteArray();
        }

        var items = service.preview("s1", dictionary, null).items();
        assertThat(items).extracting(DraftItem::suggestedValue).containsExactly("2.75", "0007");
        verify(columnService, never()).updateColumn(any(), any(), any(), any());
    }

    @Test
    @DisplayName("template download requires view permission on the subject")
    void templateRequiresSubjectView() {
        assertThat(service.dictionaryTemplate("s1")).isNotEmpty();
        verify(permissionService).requireSubject("s1", Permission.VIEW);
    }

    @Test
    @DisplayName("preview maps exact dictionary rows to deterministic column items with evidence")
    void previewDirectMatch() throws Exception {
        seedScope();
        when(llmClient.configured()).thenReturn(false);
        byte[] xlsx = xlsx(new String[][]{{"mes_inspection", "result", "检验结果", " Inspection outcome ", "结果,检验结论"}});

        List<DraftItem> items = service.preview("s1", xlsx, null).items();

        assertThat(items).hasSize(2);
        DraftItem desc = items.get(0);
        assertThat(desc.type()).isEqualTo("column_description");
        assertThat(desc.suggestedValue()).isEqualTo("Inspection outcome");
        assertThat(desc.evidence()).contains("dict").contains("row 2");
        assertThat(desc.status()).isEqualTo("ready");
        assertThat(desc.target().get("column_id")).isEqualTo("c1");
        assertThat(items.get(1).type()).isEqualTo("column_aliases");
        assertThat(items.get(1).suggestedValue()).isEqualTo("检验结果,结果,检验结论");
    }

    @Test
    @DisplayName("preview turns the business name into the first alias and splits Chinese separators")
    void previewCombinesBusinessNameAndAliases() throws Exception {
        seedScope();
        byte[] xlsx = xlsx(new String[][]{
            {"mes_inspection", "result", "数量(件,箱)、标志", "", "结果、检验结论，判定, 结果"}});

        List<DraftItem> items = service.preview("s1", xlsx, null).items();

        assertThat(items).extracting(DraftItem::field, DraftItem::suggestedValue, DraftItem::status)
            .containsExactly(tuple("aliases", "数量(件，箱)、标志,结果,检验结论,判定", "ready"));
    }

    @Test
    @DisplayName("preview treats aliases as additions: known ones are already applied, new ones overwrite nothing")
    void previewAliasesAreAdditions() throws Exception {
        seedScope();
        columnInfoDAO.findByTableId("t1").get(0).setAliases(List.of("旧别名", "检验结果", "结果"));
        byte[] xlsx = xlsx(new String[][]{
            {"mes_inspection", "result", "检验结果", "", "结果"},
            {"mes_inspection", "result", "检验结果", "", "判定"}});

        List<DraftItem> items = service.preview("s1", xlsx, null).items();

        assertThat(items).extracting(DraftItem::status, DraftItem::issues)
            .containsExactly(tuple("already_applied", List.of()), tuple("ready", List.of()));
    }

    @Test
    @DisplayName("preview lists every row without a certain column, with its position and reason")
    void previewReportsUnmatchedRows() throws Exception {
        seedScope();
        ColumnInfoPO result = columnInfoDAO.findByTableId("t1").get(0);
        when(tableInfoDAO.findById("t2")).thenReturn(Optional.of(sameNameTable()));
        when(columnInfoDAO.findByTableId("t1")).thenReturn(List.of(result, column("c2", "code")));
        when(columnInfoDAO.findByTableId("t2")).thenReturn(List.of(column("c3", "code")));
        SubjectTablePO first = new SubjectTablePO();
        first.setTableId("t1");
        SubjectTablePO second = new SubjectTablePO();
        second.setTableId("t2");
        when(subjectTableDAO.findBySubjectId("s1")).thenReturn(List.of(first, second));
        byte[] xlsx = xlsx(new String[][]{
            {"MES_INSPECTION", "Result", "检验结果", "", ""},
            {"mes_inspect", "result", "", "a", ""},
            {"mes_inspection", "reslt", "", "b", ""},
            {"", "result", "", "c", ""},
            {"mes_inspection", "code", "", "d", ""}});

        DictionaryPreview preview = service.preview("s1", xlsx, null);

        assertThat(preview.items()).hasSize(1);
        assertThat(preview.unmatchedRows()).containsExactly(
            new UnmatchedRow("dict", 3, "mes_inspect", "result", UnmatchedRow.Reason.TABLE_NOT_FOUND),
            new UnmatchedRow("dict", 4, "mes_inspection", "reslt", UnmatchedRow.Reason.COLUMN_NOT_FOUND),
            new UnmatchedRow("dict", 5, "", "result", UnmatchedRow.Reason.NAME_MISSING),
            new UnmatchedRow("dict", 6, "mes_inspection", "code", UnmatchedRow.Reason.COLUMN_AMBIGUOUS));
    }

    @Test
    @DisplayName("a row stays reported when the model proposes a column for it")
    void previewReportsRowsTheModelResolves() throws Exception {
        seedScope();
        when(llmClient.configured()).thenReturn(true);
        when(llmClient.complete(any(), any())).thenReturn("{\"suggestions\": [{\"table\": \"mes_inspection\","
            + " \"column\": \"result\", \"field\": \"description\", \"suggested_value\": \"outcome\"}]}");
        byte[] xlsx = xlsx(new String[][]{{"mes_inspection", "reslt", "", "outcome", ""}});

        DictionaryPreview preview = service.preview("s1", xlsx, null);

        assertThat(preview.items()).extracting(DraftItem::targetKey).containsExactly("mes_inspection.result");
        assertThat(preview.unmatchedRows()).containsExactly(
            new UnmatchedRow("dict", 2, "mes_inspection", "reslt", UnmatchedRow.Reason.COLUMN_NOT_FOUND));
    }

    private static TableInfoPO sameNameTable() {
        TableInfoPO table = new TableInfoPO();
        table.setId("t2");
        table.setSchema("ods");
        table.setName("mes_inspection");
        return table;
    }

    private static ColumnInfoPO column(String id, String name) {
        ColumnInfoPO column = new ColumnInfoPO();
        column.setId(id);
        column.setName(name);
        return column;
    }

    @Test
    @DisplayName("a dictionary that matches completely does not depend on the model")
    void previewMatchedDictionarySkipsLlm() throws Exception {
        seedScope();
        when(llmClient.configured()).thenReturn(true);
        when(llmClient.complete(any(), any())).thenThrow(new DatiException(ErrorCode.SM_ASSISTANT_LLM_FAILED));
        byte[] matched = xlsx(new String[][]{{"mes_inspection", "result", "检验结果", "", ""}});

        assertThat(service.preview("s1", matched, " ").items()).hasSize(1);

        byte[] unmatched = xlsx(new String[][]{{"mes_inspection", "ghost", "检验结果", "", ""}});
        assertThatThrownBy(() -> service.preview("s1", unmatched, null)).isInstanceOf(DatiException.class);
        assertThatThrownBy(() -> service.preview("s1", matched, "describe columns")).isInstanceOf(DatiException.class);
    }

    @Test
    @DisplayName("preview flags overwrite of existing description as needs_confirmation")
    void previewOverwrite() throws Exception {
        seedScope();
        when(llmClient.configured()).thenReturn(false);
        ColumnInfoPO column = columnInfoDAO.findByTableId("t1").get(0);
        column.setDescription("existing text");
        byte[] xlsx = xlsx(new String[][]{{"mes_inspection", "result", "", "new text", ""}});

        List<DraftItem> items = service.preview("s1", xlsx, null).items();

        assertThat(items.get(0).status()).isEqualTo("needs_confirmation");
        assertThat(items.get(0).issues()).contains("overwrites existing value");
    }

    @Test
    @DisplayName("preview parses llm suggestions only for in-scope columns")
    void previewLlm() {
        seedScope();
        when(llmClient.configured()).thenReturn(true);
        when(llmClient.complete(any(), any())).thenReturn(
            "{\"suggestions\": [{\"table\": \"mes_inspection\", \"column\": \"result\", \"field\": \"description\","
                + " \"suggested_value\": \"outcome\", \"evidence\": \"schema\", \"question\": null},"
                + " {\"table\": \"ghost\", \"column\": \"x\", \"field\": \"description\", \"suggested_value\": \"bad\"}]}");

        List<DraftItem> items = service.preview("s1", null, "describe columns").items();

        assertThat(items).hasSize(1);
        assertThat(items.get(0).suggestedValue()).isEqualTo("outcome");
    }

    @Test
    @DisplayName("applyItem merges aliases as a union and is idempotent")
    void applyAliases() {
        when(subjectTableDAO.findBySubjectIdAndTableId("s1", "t1")).thenReturn(Optional.of(new SubjectTablePO()));
        ColumnInfoPO column = new ColumnInfoPO();
        column.setId("c1");
        column.setAliases(List.of("existing"));
        when(columnInfoDAO.findById("c1")).thenReturn(Optional.of(column));
        DraftItem item = new DraftItem("column_aliases", null,
            Map.of("datasource_id", "ds1", "table_id", "t1", "column_id", "c1"),
            "aliases", null, "existing,new_one", null, null, null, List.of());

        assertThat(service.applyItem("s1", item)).isEqualTo("applied");
        ArgumentCaptor<ColumnInfo> captor = ArgumentCaptor.forClass(ColumnInfo.class);
        verify(columnService).updateColumn(eq("ds1"), eq("t1"), eq("c1"), captor.capture());
        assertThat(captor.getValue().getAliases()).containsExactly("existing", "new_one");

        ColumnInfoPO after = new ColumnInfoPO();
        after.setId("c1");
        after.setAliases(List.of("existing", "new_one"));
        when(columnInfoDAO.findById("c1")).thenReturn(Optional.of(after));
        assertThat(service.applyItem("s1", item)).isEqualTo("already_applied");
    }

    @Test
    @DisplayName("applyItem skips unchanged description without a write")
    void applyDescriptionNoop() {
        when(subjectTableDAO.findBySubjectIdAndTableId("s1", "t1")).thenReturn(Optional.of(new SubjectTablePO()));
        ColumnInfoPO column = new ColumnInfoPO();
        column.setId("c1");
        column.setDescription("same");
        when(columnInfoDAO.findById("c1")).thenReturn(Optional.of(column));
        DraftItem item = new DraftItem("column_description", null,
            Map.of("datasource_id", "ds1", "table_id", "t1", "column_id", "c1"),
            "description", null, "same", null, null, null, List.of());

        assertThat(service.applyItem("s1", item)).isEqualTo("already_applied");
        verify(columnService, never()).updateColumn(any(), any(), any(), any());
    }
}
