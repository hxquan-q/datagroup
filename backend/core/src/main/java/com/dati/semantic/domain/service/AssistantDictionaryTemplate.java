package com.dati.semantic.domain.service;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;

/**
 * Writes the blank xlsx field dictionary that {@link AssistantDictionaryParser} reads back. The first sheet
 * holds only the header row to fill in below; the second explains each column with an example and carries no
 * table and column headers, so the parser skips it.
 */
final class AssistantDictionaryTemplate {

    static final String DATA_SHEET = "字段字典";
    static final String GUIDE_SHEET = "填写说明";

    private static final String REQUIRED = "必填";
    private static final String OPTIONAL = "选填";

    private static final List<Column> COLUMNS = List.of(
        new Column("表名", REQUIRED, 32, "数据库中的物理表名，与主题“表”列表里的名称一致，不带库名或 Schema。",
            "t_mes_pass_station"),
        new Column("字段名", REQUIRED, 28, "该表的物理字段名，每行填写一个字段。",
            "FResult"),
        new Column("业务名称", OPTIONAL, 24, "业务上对该字段的正式叫法，导入后保存为字段的别名。",
            "过站结果"),
        new Column("描述", OPTIONAL, 52, "字段的含义、单位和取值说明。平台已有描述时，采纳后会替换原描述。",
            "工序过站的判定结果：1 合格，0 不合格"),
        new Column("别名", OPTIONAL, 36, "其他常用叫法，多个用逗号或顿号分隔。采纳后追加，不影响已有别名。",
            "判定结果、良品标志")
    );

    private static final List<Rule> RULES = List.of(
        new Rule("留空", "留空的列保留平台原值；业务名称、描述、别名全部留空的行不会导入。"),
        new Rule("表头", "可以调整列的顺序，请勿修改表头文字，也不要在表头上方插入行。"),
        new Rule("单元格", "每行都要填写表名和字段名，请勿合并单元格或填写公式。"),
        new Rule("名称核对", "表名或字段名与平台对不上的行不会直接导入，生成草稿后请核对是否有遗漏。"),
        new Rule("保存", "上传后先生成草稿，逐条采纳后才会保存到平台。"),
        new Rule("适用范围", "本模板只维护字段。表说明、码值、术语和指标请在“业务工作簿”中导出后填写。")
    );

    private AssistantDictionaryTemplate() {
    }

    static byte[] write() {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            CellStyle required = headerStyle(workbook, IndexedColors.DARK_BLUE);
            CellStyle optional = headerStyle(workbook, IndexedColors.GREY_50_PERCENT);
            CellStyle text = textStyle(workbook);
            writeDataSheet(workbook.createSheet(DATA_SHEET), required, optional, text);
            writeGuideSheet(workbook.createSheet(GUIDE_SHEET), required, text);
            workbook.write(output);
            return output.toByteArray();
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static void writeDataSheet(XSSFSheet sheet, CellStyle required, CellStyle optional, CellStyle text) {
        Row header = sheet.createRow(0);
        header.setHeightInPoints(28);
        for (int i = 0; i < COLUMNS.size(); i++) {
            Column column = COLUMNS.get(i);
            writeCell(header, i, column.name() + "（" + column.presence() + "）",
                column.presence().equals(REQUIRED) ? required : optional);
            sheet.setColumnWidth(i, column.width() * 256);
            sheet.setDefaultColumnStyle(i, text);
        }
        sheet.createFreezePane(0, 1);
    }

    private static void writeGuideSheet(XSSFSheet sheet, CellStyle header, CellStyle text) {
        writeRow(sheet, header, "项目", "是否必填", "说明", "示例");
        for (Column column : COLUMNS) {
            writeRow(sheet, text, column.name(), column.presence(), column.guide(), column.example());
        }
        for (Rule rule : RULES) {
            writeRow(sheet, text, rule.topic(), "", rule.content(), "");
        }
        int[] widths = {14, 12, 76, 44};
        for (int i = 0; i < widths.length; i++) {
            sheet.setColumnWidth(i, widths[i] * 256);
        }
        sheet.createFreezePane(0, 1);
    }

    private static void writeRow(XSSFSheet sheet, CellStyle style, String... values) {
        Row row = sheet.createRow(sheet.getPhysicalNumberOfRows());
        row.setHeightInPoints(28);
        for (int i = 0; i < values.length; i++) {
            writeCell(row, i, values[i], style);
        }
    }

    private static void writeCell(Row row, int index, String value, CellStyle style) {
        Cell cell = row.createCell(index);
        cell.setCellValue(value);
        cell.setCellStyle(style);
    }

    private static CellStyle headerStyle(XSSFWorkbook workbook, IndexedColors fill) {
        Font font = workbook.createFont();
        font.setBold(true);
        font.setColor(IndexedColors.WHITE.getIndex());
        CellStyle style = workbook.createCellStyle();
        style.setFont(font);
        style.setFillForegroundColor(fill.getIndex());
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        style.setAlignment(HorizontalAlignment.CENTER);
        style.setVerticalAlignment(VerticalAlignment.CENTER);
        return style;
    }

    /** Text format keeps codes such as 0001 exactly as typed. */
    private static CellStyle textStyle(XSSFWorkbook workbook) {
        CellStyle style = workbook.createCellStyle();
        style.setDataFormat(workbook.createDataFormat().getFormat("@"));
        style.setVerticalAlignment(VerticalAlignment.CENTER);
        style.setWrapText(true);
        return style;
    }

    private record Column(String name, String presence, int width, String guide, String example) {
    }

    private record Rule(String topic, String content) {
    }
}
