package com.dati.common;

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
 * Writes a two-sheet xlsx template. The first sheet holds a marked header row above text-formatted
 * fill-in columns; the second explains every column and rule with an example. Templates are written
 * in Chinese for the administrators who download and fill them in.
 */
public final class XlsxTemplate {

    /** Whether a column must be filled in; the label is appended to the header and shown on the guide sheet. */
    public enum Presence {
        REQUIRED("必填"),
        OPTIONAL("选填");

        private final String label;

        Presence(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public record Column(String name, Presence presence, int width, String guide, String example) {
    }

    public record Rule(String topic, String content) {
    }

    private XlsxTemplate() {
    }

    public static byte[] write(String dataSheetName, String guideSheetName, List<Column> columns, List<Rule> rules) {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            CellStyle required = headerStyle(workbook, IndexedColors.DARK_BLUE);
            CellStyle optional = headerStyle(workbook, IndexedColors.GREY_50_PERCENT);
            CellStyle text = textStyle(workbook);
            writeDataSheet(workbook.createSheet(dataSheetName), columns, required, optional, text);
            writeGuideSheet(workbook.createSheet(guideSheetName), columns, rules, required, text);
            workbook.write(output);
            return output.toByteArray();
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static void writeDataSheet(XSSFSheet sheet, List<Column> columns, CellStyle required, CellStyle optional,
                                       CellStyle text) {
        Row header = sheet.createRow(0);
        header.setHeightInPoints(28);
        for (int i = 0; i < columns.size(); i++) {
            Column column = columns.get(i);
            writeCell(header, i, column.name() + "（" + column.presence().label() + "）",
                column.presence() == Presence.REQUIRED ? required : optional);
            sheet.setColumnWidth(i, column.width() * 256);
            sheet.setDefaultColumnStyle(i, text);
        }
        sheet.createFreezePane(0, 1);
    }

    private static void writeGuideSheet(XSSFSheet sheet, List<Column> columns, List<Rule> rules, CellStyle header,
                                        CellStyle text) {
        writeRow(sheet, header, "项目", "是否必填", "说明", "示例");
        for (Column column : columns) {
            writeRow(sheet, text, column.name(), column.presence().label(), column.guide(), column.example());
        }
        for (Rule rule : rules) {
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
}
