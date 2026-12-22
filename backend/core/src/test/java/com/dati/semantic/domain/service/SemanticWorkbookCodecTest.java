package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.semantic.domain.model.SemanticWorkbook;
import com.dati.semantic.domain.model.SemanticWorkbook.Row;
import com.dati.semantic.domain.model.SemanticWorkbook.Sheet;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.SheetVisibility;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.PaneInformation;
import org.apache.poi.xssf.usermodel.XSSFRichTextString;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SemanticWorkbookCodecTest {

    private static final int MAX_BYTES = 10 * 1024 * 1024;
    private static final int MAX_ROWS_PER_SHEET = 10_000;

    private final SemanticWorkbookCodec codec = new SemanticWorkbookCodec();

    @Test
    void roundTripsAllSheetsAndPreservesRawText() {
        SemanticWorkbook workbook = new SemanticWorkbook(List.of(
            new Row(Sheet.TABLE, 2, "table-1", Map.of(
                "schema", "public",
                "table", "001_orders",
                "description", "第一行\n第二行  保留空格",
                "aliases", "订单、orders"
            )),
            new Row(Sheet.COLUMN, 3, "column-1", Map.of(
                "schema", "public",
                "table", "001_orders",
                "column", "order_id",
                "data_type", "varchar(32)",
                "description", "=1+1",
                "aliases", "单号,ID",
                "extract_value_enabled", "true"
            )),
            new Row(Sheet.VALUE, 4, "value-1", Map.of(
                "schema", "public",
                "table", "001_orders",
                "column", "status",
                "value", "001",
                "synonyms", "已创建,新建"
            )),
            new Row(Sheet.VALUE, 6, "value-2", Map.of(
                "schema", "public",
                "table", "001_orders",
                "column", "status",
                "value", "  原值空格  ",
                "synonyms", ""
            )),
            new Row(Sheet.VALUE, 8, "", Map.of(
                "schema", "public",
                "table", "001_orders",
                "column", "status",
                "value", "002",
                "synonyms", "[CLEAR]"
            )),
            new Row(Sheet.TERM, 9, "term-1", Map.of(
                "name", "GMV",
                "description", "成交总额",
                "aliases", "销售额、营收",
                "links", "public.001_orders,public.001_orders.order_id"
            )),
            new Row(Sheet.TERM, 10, "", Map.of(
                "name", "新术语",
                "description", "",
                "aliases", "",
                "links", "public.001_orders"
            )),
            new Row(Sheet.METRIC, 11, "metric-1", Map.of(
                "code", "gmv",
                "name", "成交额",
                "description", "按订单汇总成交金额",
                "aliases", "交易额,GMV",
                "owner", "数据组",
                "grain", "day",
                "fact_table", "public.001_orders"
            )),
            new Row(Sheet.METRIC, 12, "", Map.of(
                "code", "new_metric",
                "name", "新指标",
                "description", "",
                "aliases", "",
                "owner", "业务组",
                "grain", "month",
                "fact_table", "public.001_orders"
            ))
        ), "{\"tenant\":\"acme\",\"note\":\"中文元数据\"}");

        SemanticWorkbook decoded = codec.read(codec.write(workbook));

        assertThat(decoded).isEqualTo(workbook);
    }

    @Test
    void roundTripsLeadingZeroCodeValuesAndMetricCodesAsText() throws Exception {
        SemanticWorkbook workbook = new SemanticWorkbook(List.of(
            new Row(Sheet.VALUE, 2, "value-003", valueCells("003", "三")),
            new Row(Sheet.VALUE, 3, "", valueCells("004", "新增")),
            new Row(Sheet.METRIC, 2, "metric-007", Map.of(
                "code", "007", "name", "已有指标", "description", "", "aliases", "",
                "owner", "", "grain", "day", "fact_table", "public.orders"
            )),
            new Row(Sheet.METRIC, 3, "", Map.of(
                "code", "008", "name", "新增指标", "description", "", "aliases", "",
                "owner", "", "grain", "month", "fact_table", "public.orders"
            ))
        ), "{}");

        byte[] bytes = codec.write(workbook);

        assertThat(codec.read(bytes)).isEqualTo(workbook);
        try (XSSFWorkbook wb = open(bytes)) {
            XSSFSheet value = wb.getSheet("3_字段码值");
            assertThat(readString(value, 1, 3)).isEqualTo("003");
            assertThat(cellType(value, 1, 3)).isEqualTo(CellType.STRING);
            assertTextCellStyle(value, 1, 3);
            assertTextCellStyle(value, 2, 3);
            XSSFSheet metric = wb.getSheet("5_业务指标");
            assertThat(readString(metric, 1, 0)).isEqualTo("007");
            assertThat(readString(metric, 2, 0)).isEqualTo("008");
            assertThat(cellType(metric, 1, 0)).isEqualTo(CellType.STRING);
            assertThat(cellType(metric, 2, 0)).isEqualTo(CellType.STRING);
            assertTextCellStyle(metric, 1, 0);
            assertTextCellStyle(metric, 2, 0);
        }
    }

    @Test
    void writesTextFormatForCellsAndBlankTemplateColumnDefaults() throws Exception {
        byte[] bytes = codec.write(new SemanticWorkbook(List.of(), "{}"));

        try (XSSFWorkbook wb = open(bytes)) {
            XSSFSheet value = wb.getSheet("3_字段码值");
            assertTextColumnStyle(value, 3);
            XSSFSheet metric = wb.getSheet("5_业务指标");
            assertTextColumnStyle(metric, 0);
            for (int i = 1; i <= 5; i++) {
                XSSFSheet sheet = wb.getSheetAt(i);
                int columnCount = sheet.getRow(0).getLastCellNum();
                for (int column = 0; column < columnCount; column++) {
                    assertTextColumnStyle(sheet, column);
                    assertTextCellStyle(sheet, 0, column);
                }
            }
        }
    }

    @Test
    void writesExpectedStructureFormattingAndReadOnlyCells() throws Exception {
        SemanticWorkbook workbook = new SemanticWorkbook(List.of(
            new Row(Sheet.TABLE, 2, "table-1", Map.of(
                "schema", "public", "table", "001_orders", "description", "订单", "aliases", "订单"
            )),
            new Row(Sheet.COLUMN, 2, "column-1", Map.of(
                "schema", "public", "table", "001_orders", "column", "status",
                "data_type", "varchar(8)", "description", "状态", "aliases", "",
                "extract_value_enabled", "true"
            )),
            new Row(Sheet.VALUE, 2, "value-1", Map.of(
                "schema", "public", "table", "001_orders", "column", "status",
                "value", "001", "synonyms", "已创建"
            )),
            new Row(Sheet.VALUE, 3, "", Map.of(
                "schema", "public", "table", "001_orders", "column", "status",
                "value", "002", "synonyms", "处理中"
            )),
            new Row(Sheet.TERM, 2, "term-1", Map.of(
                "name", "GMV", "description", "成交额", "aliases", "", "links", "public.001_orders"
            )),
            new Row(Sheet.TERM, 3, "", Map.of(
                "name", "新术语", "description", "", "aliases", "", "links", ""
            )),
            new Row(Sheet.METRIC, 2, "metric-1", Map.of(
                "code", "gmv", "name", "成交额", "description", "", "aliases", "",
                "owner", "", "grain", "day", "fact_table", "public.001_orders"
            )),
            new Row(Sheet.METRIC, 3, "", Map.of(
                "code", "new_metric", "name", "新指标", "description", "", "aliases", "",
                "owner", "", "grain", "month", "fact_table", "public.001_orders"
            ))
        ), "{\"version\":1}");

        byte[] bytes = codec.write(workbook);

        try (XSSFWorkbook wb = open(bytes)) {
            assertThat(wb.getNumberOfSheets()).isEqualTo(7);
            List<String> names = new ArrayList<>();
            for (int i = 0; i < wb.getNumberOfSheets(); i++) {
                names.add(wb.getSheetName(i));
            }
            assertThat(names).containsExactly(
                "0_填写说明", "1_表清单", "2_字段说明", "3_字段码值",
                "4_业务术语", "5_业务指标", "_meta"
            );
            for (int i = 0; i < 6; i++) {
                assertThat(wb.getSheetVisibility(i)).isEqualTo(SheetVisibility.VISIBLE);
            }
            assertThat(wb.getSheetVisibility(6)).isEqualTo(SheetVisibility.VERY_HIDDEN);

            XSSFSheet instructions = wb.getSheet("0_填写说明");
            assertThat(readString(instructions, 0, 0)).isEqualTo("项目");
            assertThat(readString(instructions, 0, 1)).isEqualTo("说明");
            assertThat(allText(instructions)).contains("只读").contains("[CLEAR]").contains("行标识");

            assertBusinessSheet(wb.getSheet("1_表清单"), 4);
            assertBusinessSheet(wb.getSheet("2_字段说明"), 7);
            assertBusinessSheet(wb.getSheet("3_字段码值"), 5);
            assertBusinessSheet(wb.getSheet("4_业务术语"), 4);
            assertBusinessSheet(wb.getSheet("5_业务指标"), 7);

            XSSFSheet table = wb.getSheet("1_表清单");
            assertThat(readString(table, 0, 0)).contains("只读");
            assertLocked(table, 1, 0, true);
            assertLocked(table, 1, 2, false);
            assertThat(table.getColumnStyle(0).getLocked()).isTrue();
            assertThat(table.getColumnStyle(2).getLocked()).isFalse();
            assertThat(readString(table, 1, 1)).isEqualTo("001_orders");
            assertThat(cellType(table, 1, 1)).isEqualTo(CellType.STRING);

            XSSFSheet column = wb.getSheet("2_字段说明");
            assertLocked(column, 1, 6, true);
            assertLocked(column, 1, 4, false);
            assertThat(column.getColumnStyle(3).getLocked()).isTrue();

            XSSFSheet value = wb.getSheet("3_字段码值");
            assertThat(readString(value, 0, 3)).contains("只读");
            assertLocked(value, 1, 3, true);
            assertLocked(value, 1, 4, false);
            assertLocked(value, 2, 3, false);
            assertLocked(value, 2, 4, false);
            assertThat(value.getColumnStyle(3).getLocked()).isFalse();
            assertTextCellStyle(value, 1, 3);
            assertTextCellStyle(value, 1, 4);
            assertTextCellStyle(value, 2, 3);
            assertTextColumnStyle(value, 3);
            assertThat(readString(value, 1, 3)).isEqualTo("001");
            assertThat(cellType(value, 1, 3)).isEqualTo(CellType.STRING);

            XSSFSheet term = wb.getSheet("4_业务术语");
            assertLocked(term, 1, 0, true);
            assertLocked(term, 2, 0, false);
            assertThat(term.getColumnStyle(0).getLocked()).isFalse();

            XSSFSheet metric = wb.getSheet("5_业务指标");
            assertLocked(metric, 1, 0, true);
            assertLocked(metric, 1, 5, true);
            assertLocked(metric, 1, 6, true);
            assertLocked(metric, 2, 0, false);
            assertLocked(metric, 2, 5, false);
            assertLocked(metric, 2, 6, false);
            assertThat(metric.getColumnStyle(0).getLocked()).isFalse();
            assertThat(metric.getColumnStyle(5).getLocked()).isFalse();
            assertThat(metric.getColumnStyle(6).getLocked()).isFalse();
            assertTextCellStyle(metric, 1, 0);
            assertTextCellStyle(metric, 2, 0);
            assertTextColumnStyle(metric, 0);

            for (int i = 1; i <= 5; i++) {
                XSSFSheet sheet = wb.getSheetAt(i);
                for (org.apache.poi.ss.usermodel.Row row : sheet) {
                    for (Cell cell : row) {
                        assertThat(cell.getCellType()).isNotEqualTo(CellType.FORMULA);
                        assertThat(cell.getCellStyle().getDataFormatString()).isEqualTo("@");
                    }
                }
                int columnCount = sheet.getRow(0).getLastCellNum();
                for (int columnIndex = 0; columnIndex < columnCount; columnIndex++) {
                    assertTextColumnStyle(sheet, columnIndex);
                }
                assertThat(sheet.getCTWorksheet().isSetSheetProtection()).isTrue();
                assertThat(sheet.getCTWorksheet().getSheetProtection().getSheet()).isTrue();
                assertThat(sheet.getCTWorksheet().getSheetProtection().getAutoFilter()).isFalse();
                assertThat(sheet.getCTWorksheet().getSheetProtection().getSort()).isFalse();
                assertThat(sheet.getCTWorksheet().getSheetProtection().getInsertRows()).isFalse();
                assertThat(sheet.getCTWorksheet().getSheetProtection().getDeleteRows()).isFalse();
                assertLocked(sheet, 1, sheet.getRow(0).getLastCellNum() - 1, true);
            }
        }
    }

    @Test
    void roundTripsEmptyAndLongMetadata() throws Exception {
        byte[] emptyMetadataBytes = codec.write(new SemanticWorkbook(List.of(), ""));
        assertThat(codec.read(emptyMetadataBytes).metadata()).isEmpty();

        String longMetadata = "{\"version\":1,\"text\":\"" + "语义-001=ok\n".repeat(6_000) + "\"}";
        assertThat(longMetadata.length()).isGreaterThan(30_000);
        byte[] bytes = codec.write(new SemanticWorkbook(List.of(), longMetadata));

        assertThat(codec.read(bytes).metadata()).isEqualTo(longMetadata);
        String splitSurrogateMetadata = "x".repeat(29_999) + "😀" + "尾部";
        byte[] surrogateBytes = codec.write(new SemanticWorkbook(List.of(), splitSurrogateMetadata));
        assertThat(codec.read(surrogateBytes).metadata()).isEqualTo(splitSurrogateMetadata);
        try (XSSFWorkbook wb = open(bytes)) {
            XSSFSheet meta = wb.getSheet("_meta");
            assertThat(meta.getPhysicalNumberOfRows()).isGreaterThanOrEqualTo(5);
            for (int i = 3; i <= meta.getLastRowNum(); i++) {
                String chunk = meta.getRow(i).getCell(1).getStringCellValue();
                assertThat(chunk.length()).isLessThanOrEqualTo(32_767);
            }
        }
    }

    @Test
    void preservesSortedDeletedNewAndGappedRows() {
        SemanticWorkbook workbook = new SemanticWorkbook(List.of(
            new Row(Sheet.VALUE, 6, "value-6", valueCells("006", "六")),
            new Row(Sheet.VALUE, 3, "value-3", valueCells("003", "三")),
            new Row(Sheet.VALUE, 5, "", valueCells("005", "新增")),
            new Row(Sheet.VALUE, 2, "value-2", valueCells("001", "二"))
        ), "{}");

        SemanticWorkbook decoded = codec.read(codec.write(workbook));

        assertThat(decoded.rows()).extracting(Row::rowNumber).containsExactly(2, 3, 5, 6);
        assertThat(decoded.rows()).extracting(Row::rowId).containsExactly("value-2", "value-3", "", "value-6");
        assertThat(decoded.rows()).extracting(row -> row.cells().get("value"))
            .containsExactly("001", "003", "005", "006");
    }

    @Test
    void readsFormulaCellsAsTextWithoutEvaluatingThem() throws Exception {
        SemanticWorkbook workbook = new SemanticWorkbook(List.of(
            new Row(Sheet.TABLE, 2, "table-1", Map.of(
                "schema", "public", "table", "orders", "description", "订单", "aliases", ""
            ))
        ), "{}");
        byte[] bytes;
        try (XSSFWorkbook wb = open(codec.write(workbook));
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            wb.getSheet("1_表清单").getRow(1).getCell(2).setCellFormula("1/0");
            wb.write(out);
            bytes = out.toByteArray();
        }

        SemanticWorkbook decoded = codec.read(bytes);

        assertThat(decoded.rows().get(0).cells().get("description")).isEqualTo("=1/0");
    }

    @Test
    void rejectsMissingMetadataAndCorruptedStructure() throws Exception {
        byte[] valid = codec.write(new SemanticWorkbook(List.of(
            new Row(Sheet.TABLE, 2, "table-1", Map.of(
                "schema", "public", "table", "orders", "description", "订单", "aliases", ""
            ))
        ), "{}"));

        try (XSSFWorkbook wb = open(valid);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            wb.removeSheetAt(6);
            wb.write(out);
            assertInvalidFormat(out.toByteArray(), "_meta");
        }

        try (XSSFWorkbook wb = open(valid);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            wb.setSheetVisibility(6, SheetVisibility.VISIBLE);
            wb.write(out);
            assertInvalidFormat(out.toByteArray(), "_meta");
        }

        try (XSSFWorkbook wb = open(valid);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            wb.getSheet("_meta").getRow(1).getCell(1)
                .setCellValue(new XSSFRichTextString("999999999"));
            wb.write(out);
            assertInvalidFormat(out.toByteArray(), "10 MB");
        }

        try (XSSFWorkbook wb = open(valid);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            wb.getSheet("1_表清单").getRow(0).getCell(1)
                .setCellValue(new XSSFRichTextString("错误表头"));
            wb.write(out);
            assertInvalidFormat(out.toByteArray(), "header");
        }

        try (XSSFWorkbook wb = open(valid);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            wb.setSheetName(1, "1_错误表");
            wb.write(out);
            assertInvalidFormat(out.toByteArray(), "sheet");
        }
    }

    @Test
    void rejectsInvalidInputsAndContractViolations() {
        assertInvalidFormat(() -> codec.read(null), "empty");
        assertInvalidFormat(() -> codec.read(new byte[0]), "empty");
        assertInvalidFormat(() -> codec.read(new byte[MAX_BYTES + 1]), "10 MB");
        assertInvalidFormat(() -> codec.read("not an xlsx".getBytes(StandardCharsets.UTF_8)), "workbook");

        assertInvalidFormat(() -> codec.write(null), "workbook");
        assertInvalidFormat(() -> codec.write(new SemanticWorkbook(null, "{}")), "rows");
        assertInvalidFormat(() -> codec.write(new SemanticWorkbook(List.of(), null)), "metadata");
        assertInvalidFormat(
            () -> codec.write(new SemanticWorkbook(List.of(), "x".repeat(MAX_BYTES + 1))),
            "10 MB"
        );
        assertInvalidFormat(() -> codec.write(new SemanticWorkbook(List.of(
            new Row(Sheet.TABLE, 2, "table-1", Map.of("schema", "public", "sql", "select 1"))
        ), "{}")), "cell key");
        assertInvalidFormat(() -> codec.write(new SemanticWorkbook(List.of(
            new Row(Sheet.TABLE, 2, "table-1", Map.of("schema", "public", "table", "a")),
            new Row(Sheet.TABLE, 3, "table-1", Map.of("schema", "public", "table", "b"))
        ), "{}")), "rowId");
        assertInvalidFormat(() -> codec.write(new SemanticWorkbook(List.of(
            new Row(Sheet.TABLE, 1, "table-1", Map.of("schema", "public", "table", "a"))
        ), "{}")), "row number");
    }

    @Test
    void enforcesTenThousandRowLimitOnWriteAndRead() throws Exception {
        List<Row> rows = IntStream.range(0, MAX_ROWS_PER_SHEET)
            .mapToObj(i -> new Row(Sheet.METRIC, i + 2, "metric-" + i, Map.of("code", "m_" + i)))
            .toList();
        byte[] bytes = codec.write(new SemanticWorkbook(rows, "{}"));
        assertThat(codec.read(bytes).rows()).hasSize(MAX_ROWS_PER_SHEET);

        List<Row> tooMany = new ArrayList<>(rows);
        tooMany.add(new Row(Sheet.METRIC, MAX_ROWS_PER_SHEET + 2, "metric-over",
            Map.of("code", "m_over")));
        assertInvalidFormat(() -> codec.write(new SemanticWorkbook(tooMany, "{}")), "10000");

        byte[] oversizedRows;
        try (XSSFWorkbook wb = open(bytes);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            org.apache.poi.ss.usermodel.Row extra = wb.getSheet("5_业务指标")
                .createRow(MAX_ROWS_PER_SHEET + 1);
            extra.createCell(0).setCellValue(new XSSFRichTextString("m_over"));
            extra.createCell(7).setCellValue(new XSSFRichTextString("metric-over"));
            wb.write(out);
            oversizedRows = out.toByteArray();
        }
        assertInvalidFormat(() -> codec.read(oversizedRows), "10000");
    }

    private static Map<String, String> valueCells(String value, String synonyms) {
        return Map.of(
            "schema", "public",
            "table", "orders",
            "column", "status",
            "value", value,
            "synonyms", synonyms
        );
    }

    private static XSSFWorkbook open(byte[] bytes) throws Exception {
        return new XSSFWorkbook(new ByteArrayInputStream(bytes));
    }

    private static void assertBusinessSheet(XSSFSheet sheet, int visibleColumns) {
        PaneInformation pane = sheet.getPaneInformation();
        assertThat(pane).isNotNull();
        assertThat((int) pane.getHorizontalSplitPosition()).isEqualTo(1);
        assertThat(sheet.getCTWorksheet().getAutoFilter()).isNotNull();
        CellRangeAddress range = CellRangeAddress.valueOf(
            sheet.getCTWorksheet().getAutoFilter().getRef());
        assertThat(range.getFirstRow()).isZero();
        assertThat(range.getFirstColumn()).isZero();
        assertThat(range.getLastColumn()).isEqualTo(visibleColumns);
        assertThat(sheet.isColumnHidden(visibleColumns)).isTrue();
        assertThat(sheet.getColumnWidth(0)).isGreaterThan(10 * 256);
        assertThat(sheet.getColumnWidth(visibleColumns)).isGreaterThan(10 * 256);
    }

    private static void assertLocked(XSSFSheet sheet, int rowIndex, int columnIndex, boolean locked) {
        assertThat(sheet.getRow(rowIndex).getCell(columnIndex).getCellStyle().getLocked())
            .isEqualTo(locked);
    }

    private static void assertTextCellStyle(XSSFSheet sheet, int rowIndex, int columnIndex) {
        assertThat(sheet.getRow(rowIndex).getCell(columnIndex).getCellStyle().getDataFormatString())
            .isEqualTo("@");
    }

    private static void assertTextColumnStyle(XSSFSheet sheet, int columnIndex) {
        assertThat(sheet.getColumnStyle(columnIndex).getDataFormatString()).isEqualTo("@");
    }

    private static CellType cellType(XSSFSheet sheet, int rowIndex, int columnIndex) {
        return sheet.getRow(rowIndex).getCell(columnIndex).getCellType();
    }

    private static String readString(XSSFSheet sheet, int rowIndex, int columnIndex) {
        return sheet.getRow(rowIndex).getCell(columnIndex).getStringCellValue();
    }

    private static String allText(XSSFSheet sheet) {
        StringBuilder text = new StringBuilder();
        for (org.apache.poi.ss.usermodel.Row row : sheet) {
            for (Cell cell : row) {
                if (cell.getCellType() == CellType.STRING) {
                    text.append(cell.getStringCellValue()).append('\n');
                }
            }
        }
        return text.toString();
    }

    private static void assertInvalidFormat(byte[] bytes, String expectedMessagePart) {
        assertThatThrownBy(() -> new SemanticWorkbookCodec().read(bytes))
            .isInstanceOfSatisfying(DatiException.class, error -> {
                assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);
                assertThat(error.getMessage()).containsIgnoringCase(expectedMessagePart);
            });
    }

    private static void assertInvalidFormat(DatiException error, String expectedMessagePart) {
        assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);
        assertThat(error.getMessage()).containsIgnoringCase(expectedMessagePart);
    }

    private void assertInvalidFormat(org.assertj.core.api.ThrowableAssert.ThrowingCallable call,
                                     String expectedMessagePart) {
        assertThatThrownBy(call)
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertInvalidFormat(error, expectedMessagePart));
    }
}
