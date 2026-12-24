package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Parses xlsx field dictionaries into rows. Expected header columns (order-insensitive,
 * Chinese or English): table name, column name, business name, description, aliases. A header
 * may end with a "（必填）" or "（选填）" marker, as {@link AssistantDictionaryTemplate} writes them.
 * Every row keeps its sheet name and row number for traceability.
 */
@Component
public class AssistantDictionaryParser {

    public record DictionaryRow(String sheet, int rowNumber, String tableName, String columnName,
                                String businessName, String description, String aliases) {
    }

    public List<DictionaryRow> parse(byte[] xlsx) {
        List<DictionaryRow> rows = new ArrayList<>();
        DataFormatter formatter = new DataFormatter(Locale.ROOT);
        try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            for (int s = 0; s < workbook.getNumberOfSheets(); s++) {
                Sheet sheet = workbook.getSheetAt(s);
                Row header = sheet.getRow(sheet.getFirstRowNum());
                if (header == null) {
                    continue;
                }
                int[] columns = mapHeader(header);
                if (columns[0] < 0 || columns[1] < 0) {
                    continue;
                }
                for (int r = sheet.getFirstRowNum() + 1; r <= sheet.getLastRowNum(); r++) {
                    Row row = sheet.getRow(r);
                    if (row == null) {
                        continue;
                    }
                    String tableName = cell(row, columns[0], formatter);
                    String columnName = cell(row, columns[1], formatter);
                    if (tableName.isBlank() && columnName.isBlank()) {
                        continue;
                    }
                    rows.add(new DictionaryRow(sheet.getSheetName(), r + 1, tableName, columnName,
                        cell(row, columns[2], formatter), cell(row, columns[3], formatter),
                        cell(row, columns[4], formatter)));
                }
            }
        } catch (java.io.IOException e) {
            throw new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, "unreadable xlsx dictionary");
        }
        return rows;
    }

    /** Column indexes: 0 table, 1 column, 2 business name, 3 description, 4 aliases. -1 when absent. */
    private int[] mapHeader(Row header) {
        int[] idx = new int[]{-1, -1, -1, -1, -1};
        for (Cell cell : header) {
            if (cell.getCellType() != CellType.STRING) continue;
            String name = cell.getStringCellValue().trim().replaceFirst("\\s*[（(](必填|选填)[）)]$", "")
                .toLowerCase(Locale.ROOT);
            if (name.matches("table(_name)?|表名|table name")) idx[0] = cell.getColumnIndex();
            else if (name.matches("column(_name)?|字段名|列名|column name|field(_name)?")) idx[1] = cell.getColumnIndex();
            else if (name.matches("business(_name)?|业务名称|中文名|business name")) idx[2] = cell.getColumnIndex();
            else if (name.matches("description|描述|说明|comment")) idx[3] = cell.getColumnIndex();
            else if (name.matches("aliases?|别名")) idx[4] = cell.getColumnIndex();
        }
        return idx;
    }

    private String cell(Row row, int index, DataFormatter formatter) {
        if (index < 0) {
            return "";
        }
        Cell cell = row.getCell(index);
        if (cell == null) {
            return "";
        }
        return switch (cell.getCellType()) {
            case STRING -> cell.getStringCellValue().trim();
            case NUMERIC -> formatter.formatCellValue(cell).trim();
            case BOOLEAN -> String.valueOf(cell.getBooleanCellValue());
            default -> "";
        };
    }
}
