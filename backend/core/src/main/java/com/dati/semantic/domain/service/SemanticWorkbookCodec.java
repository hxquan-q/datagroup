package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.semantic.domain.model.SemanticWorkbook;
import com.dati.semantic.domain.model.SemanticWorkbook.Row;
import com.dati.semantic.domain.model.SemanticWorkbook.Sheet;
import org.apache.poi.ss.SpreadsheetVersion;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.FormulaError;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row.MissingCellPolicy;
import org.apache.poi.ss.usermodel.SheetVisibility;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFRichTextString;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

@Component
public class SemanticWorkbookCodec {

    private static final int MAX_BYTES = 10 * 1024 * 1024;
    private static final int MAX_ROWS_PER_SHEET = 10_000;
    private static final int MAX_CELL_LENGTH = 32_767;
    private static final int METADATA_CHUNK_SIZE = 30_000;
    private static final String INSTRUCTIONS_SHEET = "0_填写说明";
    private static final String META_SHEET = "_meta";
    private static final String ROW_ID_HEADER = "行标识（只读，勿改）";
    private static final String META_KEY = "metadata_length";
    private static final String META_COUNT = "metadata_chunk_count";
    private static final String META_CHUNK_PREFIX = "metadata_chunk_";
    private static final String CLEAR_TOKEN = "[CLEAR]";

    private static final List<Instruction> INSTRUCTIONS = List.of(
        new Instruction("用途",
            "本工作簿用于批量维护表描述与别名，以及字段码值、业务术语和业务指标需求。"),
        new Instruction("只读与可填写",
            "表头标注“只读”或“已有行只读”的列是系统标识；只读单元格带灰色底纹并受保护，请勿修改。"),
        new Instruction("可新增内容",
            "可新增码值、业务术语和业务指标；新增行请保持隐藏列“行标识（只读，勿改）”为空。"),
        new Instruction("行标识与排序筛选",
            "筛选或排序前请选中整行操作，隐藏列中的行标识会随整行移动，请勿单独改写行标识列。"),
        new Instruction("空白与清空",
            "空白单元格保留原值；填写 " + CLEAR_TOKEN + " 表示清空；删除整行或留空不作删除。"),
        new Instruction("文本格式",
            "所有内容按文本保存，请勿填写公式或 SQL；前导零、等号、空格与换行会原样保留。"),
        new Instruction("隐藏元数据",
            "隐藏工作表 " + META_SHEET + " 由系统维护，请勿修改、取消隐藏或删除。")
    );

    private static final List<SheetSpec> SHEET_SPECS = List.of(
        new SheetSpec(Sheet.TABLE, "1_表清单", List.of(
            new ColumnSpec("schema", "Schema（只读）", 18, Access.ALWAYS_READ_ONLY),
            new ColumnSpec("table", "表名（只读）", 28, Access.ALWAYS_READ_ONLY),
            new ColumnSpec("description", "业务描述（可填写）", 48, Access.EDITABLE),
            new ColumnSpec("aliases", "别名（可填写，中英文逗号或顿号分隔）", 34, Access.EDITABLE)
        )),
        new SheetSpec(Sheet.COLUMN, "2_字段说明", List.of(
            new ColumnSpec("schema", "Schema（只读）", 18, Access.ALWAYS_READ_ONLY),
            new ColumnSpec("table", "表名（只读）", 26, Access.ALWAYS_READ_ONLY),
            new ColumnSpec("column", "字段名（只读）", 24, Access.ALWAYS_READ_ONLY),
            new ColumnSpec("data_type", "数据类型（只读）", 20, Access.ALWAYS_READ_ONLY),
            new ColumnSpec("description", "业务描述（可填写）", 44, Access.EDITABLE),
            new ColumnSpec("aliases", "别名（可填写，中英文逗号或顿号分隔）", 34, Access.EDITABLE),
            new ColumnSpec("extract_value_enabled", "值抽取开关（只读）", 22, Access.ALWAYS_READ_ONLY)
        )),
        new SheetSpec(Sheet.VALUE, "3_字段码值", List.of(
            new ColumnSpec("schema", "Schema（已有行只读）", 18, Access.EXISTING_READ_ONLY),
            new ColumnSpec("table", "表名（已有行只读）", 26, Access.EXISTING_READ_ONLY),
            new ColumnSpec("column", "字段名（已有行只读）", 24, Access.EXISTING_READ_ONLY),
            new ColumnSpec("value", "原始值（已有行只读）", 28, Access.EXISTING_READ_ONLY),
            new ColumnSpec("synonyms", "同义词（可填写，中英文逗号或顿号分隔）", 40, Access.EDITABLE)
        )),
        new SheetSpec(Sheet.TERM, "4_业务术语", List.of(
            new ColumnSpec("name", "术语名（已有行只读）", 28, Access.EXISTING_READ_ONLY),
            new ColumnSpec("description", "业务说明（可填写）", 46, Access.EDITABLE),
            new ColumnSpec("aliases", "别名（可填写，中英文逗号或顿号分隔）", 34, Access.EDITABLE),
            new ColumnSpec("links", "关联对象（可填写 schema.table 或 schema.table.column）", 46, Access.EDITABLE)
        )),
        new SheetSpec(Sheet.METRIC, "5_业务指标", List.of(
            new ColumnSpec("code", "指标编码（已有行只读）", 24, Access.EXISTING_READ_ONLY),
            new ColumnSpec("name", "指标名称（可填写）", 30, Access.EDITABLE),
            new ColumnSpec("description", "口径说明（可填写）", 46, Access.EDITABLE),
            new ColumnSpec("aliases", "别名（可填写，中英文逗号或顿号分隔）", 34, Access.EDITABLE),
            new ColumnSpec("owner", "负责人（可填写）", 22, Access.EDITABLE),
            new ColumnSpec("grain", "时间粒度（已有行只读）", 22, Access.EXISTING_READ_ONLY),
            new ColumnSpec("fact_table", "事实表（已有行只读）", 32, Access.EXISTING_READ_ONLY)
        ))
    );

    private static final Map<Sheet, SheetSpec> SPEC_BY_SHEET = buildSpecMap();

    public byte[] write(SemanticWorkbook source) {
        validateSource(source);
        EnumMap<Sheet, List<Row>> rowsBySheet = groupAndValidateRows(source);
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            Styles styles = createStyles(workbook);
            writeInstructionsSheet(workbook, styles);
            for (SheetSpec spec : SHEET_SPECS) {
                writeBusinessSheet(workbook, spec, rowsBySheet.get(spec.sheet()), styles);
            }
            writeMetaSheet(workbook, source.metadata(), styles);
            workbook.setForceFormulaRecalculation(false);
            workbook.write(output);
            byte[] bytes = output.toByteArray();
            if (bytes.length > MAX_BYTES) {
                throw invalid("Workbook size exceeds 10 MB limit");
            }
            return bytes;
        } catch (IOException | RuntimeException error) {
            if (error instanceof DatiException datiException) {
                throw datiException;
            }
            throw invalid("Unable to write workbook: " + describe(error));
        }
    }

    public SemanticWorkbook read(byte[] content) {
        if (content == null || content.length == 0) {
            throw invalid("Workbook file is empty");
        }
        if (content.length > MAX_BYTES) {
            throw invalid("Workbook file exceeds 10 MB limit");
        }
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(content))) {
            validateWorkbookStructure(workbook);
            String metadata = readMetaSheet(workbook.getSheetAt(6));
            List<Row> rows = new ArrayList<>();
            for (int i = 0; i < SHEET_SPECS.size(); i++) {
                SheetSpec spec = SHEET_SPECS.get(i);
                readBusinessSheet(workbook.getSheetAt(i + 1), spec, rows);
            }
            return new SemanticWorkbook(Collections.unmodifiableList(rows), metadata);
        } catch (DatiException error) {
            throw error;
        } catch (Exception error) {
            throw invalid("Invalid workbook: " + describe(error));
        }
    }

    private void validateSource(SemanticWorkbook source) {
        if (source == null) {
            throw invalid("Workbook is required");
        }
        if (source.rows() == null) {
            throw invalid("Workbook rows are required");
        }
        if (source.metadata() == null) {
            throw invalid("Workbook metadata is required");
        }
        if (source.metadata().length() > MAX_BYTES) {
            throw invalid("Workbook size exceeds 10 MB limit");
        }
    }

    private EnumMap<Sheet, List<Row>> groupAndValidateRows(SemanticWorkbook source) {
        EnumMap<Sheet, List<Row>> grouped = new EnumMap<>(Sheet.class);
        EnumMap<Sheet, Set<Integer>> rowNumbers = new EnumMap<>(Sheet.class);
        EnumMap<Sheet, Set<String>> rowIds = new EnumMap<>(Sheet.class);
        for (Sheet sheet : Sheet.values()) {
            grouped.put(sheet, new ArrayList<>());
            rowNumbers.put(sheet, new HashSet<>());
            rowIds.put(sheet, new HashSet<>());
        }
        int maxRowNumber = SpreadsheetVersion.EXCEL2007.getMaxRows();
        for (Row row : source.rows()) {
            if (row == null) {
                throw invalid("Workbook row is required");
            }
            SheetSpec spec = SPEC_BY_SHEET.get(row.sheet());
            if (spec == null) {
                throw invalid("Unsupported sheet in workbook row");
            }
            if (row.rowNumber() < 2 || row.rowNumber() > maxRowNumber) {
                throw invalid("Invalid row number on sheet " + spec.sheetName() + ": " + row.rowNumber());
            }
            if (row.rowId() == null) {
                throw invalid("RowId is required on sheet " + spec.sheetName());
            }
            if (row.cells() == null) {
                throw invalid("Cells are required on sheet " + spec.sheetName() + " row " + row.rowNumber());
            }
            if (row.rowId().length() > MAX_CELL_LENGTH) {
                throw invalid("RowId exceeds Excel cell limit on sheet " + spec.sheetName());
            }
            if (!rowNumbers.get(row.sheet()).add(row.rowNumber())) {
                throw invalid("Duplicate row number on sheet " + spec.sheetName() + ": " + row.rowNumber());
            }
            if (!row.rowId().isEmpty() && !rowIds.get(row.sheet()).add(row.rowId())) {
                throw invalid("Duplicate rowId on sheet " + spec.sheetName() + ": " + row.rowId());
            }
            for (Map.Entry<String, String> cell : row.cells().entrySet()) {
                if (!spec.containsKey(cell.getKey())) {
                    throw invalid("Unknown cell key on sheet " + spec.sheetName() + ": " + cell.getKey());
                }
                if (cell.getValue() == null) {
                    throw invalid("Cell value is required for " + cell.getKey());
                }
                if (cell.getValue().length() > MAX_CELL_LENGTH) {
                    throw invalid("Cell value exceeds Excel cell limit for " + cell.getKey());
                }
            }
            grouped.get(row.sheet()).add(row);
        }
        for (SheetSpec spec : SHEET_SPECS) {
            List<Row> rows = grouped.get(spec.sheet());
            if (rows.size() > MAX_ROWS_PER_SHEET) {
                throw invalid("Sheet " + spec.sheetName() + " exceeds 10000 rows");
            }
            rows.sort(Comparator.comparingInt(Row::rowNumber));
        }
        return grouped;
    }

    private Styles createStyles(XSSFWorkbook workbook) {
        short textFormat = workbook.createDataFormat().getFormat("@");
        Font headerFont = workbook.createFont();
        headerFont.setBold(true);
        headerFont.setColor(IndexedColors.WHITE.getIndex());

        XSSFCellStyle header = workbook.createCellStyle();
        header.setFont(headerFont);
        header.setFillForegroundColor(IndexedColors.DARK_BLUE.getIndex());
        header.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        header.setAlignment(HorizontalAlignment.CENTER);
        header.setVerticalAlignment(VerticalAlignment.CENTER);
        header.setWrapText(true);
        header.setLocked(true);
        header.setDataFormat(textFormat);

        XSSFCellStyle readOnly = workbook.createCellStyle();
        readOnly.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
        readOnly.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        readOnly.setVerticalAlignment(VerticalAlignment.TOP);
        readOnly.setWrapText(true);
        readOnly.setLocked(true);
        readOnly.setDataFormat(textFormat);

        XSSFCellStyle editable = workbook.createCellStyle();
        editable.setFillForegroundColor(IndexedColors.WHITE.getIndex());
        editable.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        editable.setVerticalAlignment(VerticalAlignment.TOP);
        editable.setWrapText(true);
        editable.setLocked(false);
        editable.setDataFormat(textFormat);
        return new Styles(header, readOnly, editable);
    }

    private void writeInstructionsSheet(XSSFWorkbook workbook, Styles styles) {
        XSSFSheet sheet = workbook.createSheet(INSTRUCTIONS_SHEET);
        org.apache.poi.ss.usermodel.Row header = sheet.createRow(0);
        writeText(header, 0, "项目", styles.header());
        writeText(header, 1, "说明", styles.header());
        header.setHeightInPoints(28);
        int rowIndex = 1;
        for (Instruction instruction : INSTRUCTIONS) {
            org.apache.poi.ss.usermodel.Row row = sheet.createRow(rowIndex++);
            writeText(row, 0, instruction.item(), styles.readOnly());
            writeText(row, 1, instruction.description(), styles.editable());
            row.setHeightInPoints(34);
        }
        sheet.setColumnWidth(0, 24 * 256);
        sheet.setColumnWidth(1, 96 * 256);
        sheet.createFreezePane(0, 1);
    }

    private void writeBusinessSheet(XSSFWorkbook workbook, SheetSpec spec, List<Row> rows, Styles styles) {
        XSSFSheet sheet = workbook.createSheet(spec.sheetName());
        org.apache.poi.ss.usermodel.Row header = sheet.createRow(0);
        for (int columnIndex = 0; columnIndex < spec.columns().size(); columnIndex++) {
            writeText(header, columnIndex, spec.columns().get(columnIndex).header(), styles.header());
        }
        int rowIdColumn = spec.rowIdColumn();
        writeText(header, rowIdColumn, ROW_ID_HEADER, styles.header());
        header.setHeightInPoints(34);

        for (Row row : rows) {
            org.apache.poi.ss.usermodel.Row excelRow = sheet.createRow(row.rowNumber() - 1);
            boolean existing = !row.rowId().isEmpty();
            for (int columnIndex = 0; columnIndex < spec.columns().size(); columnIndex++) {
                ColumnSpec column = spec.columns().get(columnIndex);
                String value = row.cells().getOrDefault(column.key(), "");
                XSSFCellStyle style = isLocked(column, existing) ? styles.readOnly() : styles.editable();
                writeText(excelRow, columnIndex, value, style);
            }
            writeText(excelRow, rowIdColumn, row.rowId(), styles.readOnly());
        }

        for (int columnIndex = 0; columnIndex < spec.columns().size(); columnIndex++) {
            ColumnSpec column = spec.columns().get(columnIndex);
            sheet.setColumnWidth(columnIndex, column.width() * 256);
            sheet.setDefaultColumnStyle(columnIndex,
                isLocked(column, false) ? styles.readOnly() : styles.editable());
        }
        sheet.setColumnWidth(rowIdColumn, 28 * 256);
        sheet.setDefaultColumnStyle(rowIdColumn, styles.readOnly());
        sheet.setColumnHidden(rowIdColumn, true);
        sheet.createFreezePane(0, 1);
        int lastRow = Math.max(0, sheet.getLastRowNum());
        sheet.setAutoFilter(new CellRangeAddress(0, lastRow, 0, rowIdColumn));

        sheet.protectSheet("");
        sheet.lockAutoFilter(false);
        sheet.lockSort(false);
        sheet.lockInsertRows(false);
        sheet.lockDeleteRows(false);
        sheet.lockFormatColumns(false);
        sheet.lockFormatRows(false);
        sheet.lockSelectLockedCells(false);
        sheet.lockSelectUnlockedCells(false);
    }

    private void writeMetaSheet(XSSFWorkbook workbook, String metadata, Styles styles) {
        List<String> chunks = splitMetadata(metadata);
        XSSFSheet sheet = workbook.createSheet(META_SHEET);
        org.apache.poi.ss.usermodel.Row header = sheet.createRow(0);
        writeText(header, 0, "key", styles.header());
        writeText(header, 1, "value", styles.header());

        org.apache.poi.ss.usermodel.Row lengthRow = sheet.createRow(1);
        writeText(lengthRow, 0, META_KEY, styles.readOnly());
        writeText(lengthRow, 1, String.valueOf(metadata.length()), styles.readOnly());

        org.apache.poi.ss.usermodel.Row countRow = sheet.createRow(2);
        writeText(countRow, 0, META_COUNT, styles.readOnly());
        writeText(countRow, 1, String.valueOf(chunks.size()), styles.readOnly());

        for (int index = 0; index < chunks.size(); index++) {
            org.apache.poi.ss.usermodel.Row chunkRow = sheet.createRow(index + 3);
            writeText(chunkRow, 0, META_CHUNK_PREFIX + index, styles.readOnly());
            writeText(chunkRow, 1, chunks.get(index), styles.readOnly());
        }
        sheet.setColumnWidth(0, 28 * 256);
        sheet.setColumnWidth(1, 100 * 256);
        sheet.protectSheet("");
        workbook.setSheetVisibility(workbook.getSheetIndex(sheet), SheetVisibility.VERY_HIDDEN);
    }

    private void validateWorkbookStructure(XSSFWorkbook workbook) {
        if (workbook.getNumberOfSheets() != SHEET_SPECS.size() + 2) {
            throw invalid("Invalid workbook sheet count or missing metadata sheet " + META_SHEET);
        }
        if (!INSTRUCTIONS_SHEET.equals(workbook.getSheetName(0))) {
            throw invalid("Invalid workbook sheet order: expected " + INSTRUCTIONS_SHEET);
        }
        if (workbook.getSheetVisibility(0) != SheetVisibility.VISIBLE) {
            throw invalid("Invalid workbook sheet visibility for " + INSTRUCTIONS_SHEET);
        }
        for (int i = 0; i < SHEET_SPECS.size(); i++) {
            SheetSpec spec = SHEET_SPECS.get(i);
            String actualName = workbook.getSheetName(i + 1);
            if (!spec.sheetName().equals(actualName)) {
                throw invalid("Invalid workbook sheet order: expected " + spec.sheetName() + " but found " + actualName);
            }
            if (workbook.getSheetVisibility(i + 1) != SheetVisibility.VISIBLE) {
                throw invalid("Invalid workbook sheet visibility for " + spec.sheetName());
            }
        }
        if (!META_SHEET.equals(workbook.getSheetName(6))) {
            throw invalid("Missing metadata sheet " + META_SHEET);
        }
        if (workbook.getSheetVisibility(6) != SheetVisibility.VERY_HIDDEN) {
            throw invalid("Metadata sheet " + META_SHEET + " must be very hidden");
        }
    }

    private void readBusinessSheet(XSSFSheet sheet, SheetSpec spec, List<Row> result) {
        validateHeaders(sheet, spec);
        Set<String> rowIds = new HashSet<>();
        int rowCount = 0;
        for (org.apache.poi.ss.usermodel.Row excelRow : sheet) {
            if (excelRow.getRowNum() == 0) {
                continue;
            }
            for (Cell cell : excelRow) {
                if (cell.getColumnIndex() > spec.rowIdColumn() && !readCell(cell).isEmpty()) {
                    throw invalid("Unexpected cell on sheet " + spec.sheetName()
                        + " row " + (excelRow.getRowNum() + 1));
                }
            }
            String rowId = readCell(excelRow.getCell(spec.rowIdColumn(), MissingCellPolicy.RETURN_BLANK_AS_NULL));
            Map<String, String> cells = new LinkedHashMap<>();
            boolean hasContent = !rowId.isEmpty();
            for (int i = 0; i < spec.columns().size(); i++) {
                String key = spec.columns().get(i).key();
                String value = readCell(excelRow.getCell(i, MissingCellPolicy.RETURN_BLANK_AS_NULL));
                cells.put(key, value);
                if (!value.isEmpty()) {
                    hasContent = true;
                }
            }
            if (!hasContent) {
                continue;
            }
            rowCount++;
            if (rowCount > MAX_ROWS_PER_SHEET) {
                throw invalid("Sheet " + spec.sheetName() + " exceeds 10000 rows");
            }
            if (!rowId.isEmpty() && !rowIds.add(rowId)) {
                throw invalid("Duplicate rowId on sheet " + spec.sheetName() + ": " + rowId);
            }
            result.add(new Row(
                spec.sheet(),
                excelRow.getRowNum() + 1,
                rowId,
                Collections.unmodifiableMap(cells)
            ));
        }
    }

    private void validateHeaders(XSSFSheet sheet, SheetSpec spec) {
        org.apache.poi.ss.usermodel.Row header = sheet.getRow(0);
        if (header == null) {
            throw invalid("Missing header row on sheet " + spec.sheetName());
        }
        for (int i = 0; i < spec.columns().size(); i++) {
            String expected = spec.columns().get(i).header();
            String actual = readCell(header.getCell(i, MissingCellPolicy.RETURN_BLANK_AS_NULL));
            if (!expected.equals(actual)) {
                throw invalid("Invalid header on sheet " + spec.sheetName() + " column " + (i + 1));
            }
        }
        int rowIdColumn = spec.rowIdColumn();
        String actualRowIdHeader = readCell(
            header.getCell(rowIdColumn, MissingCellPolicy.RETURN_BLANK_AS_NULL));
        if (!ROW_ID_HEADER.equals(actualRowIdHeader)) {
            throw invalid("Invalid rowId header on sheet " + spec.sheetName());
        }
        for (Cell cell : header) {
            if (cell.getColumnIndex() > rowIdColumn && !readCell(cell).isEmpty()) {
                throw invalid("Unexpected header on sheet " + spec.sheetName());
            }
        }
    }

    private String readMetaSheet(XSSFSheet sheet) {
        org.apache.poi.ss.usermodel.Row header = sheet.getRow(0);
        if (header == null
            || !"key".equals(readCell(header.getCell(0)))
            || !"value".equals(readCell(header.getCell(1)))) {
            throw invalid("Invalid metadata sheet header");
        }
        Integer metadataLength = null;
        Integer chunkCount = null;
        Map<Integer, String> chunks = new TreeMap<>();
        for (org.apache.poi.ss.usermodel.Row row : sheet) {
            if (row.getRowNum() == 0) {
                continue;
            }
            String key = readCell(row.getCell(0));
            String value = readCell(row.getCell(1));
            if (key.isEmpty() && value.isEmpty()) {
                continue;
            }
            for (Cell cell : row) {
                if (cell.getColumnIndex() > 1 && !readCell(cell).isEmpty()) {
                    throw invalid("Invalid metadata sheet data");
                }
            }
            if (META_KEY.equals(key)) {
                if (metadataLength != null) {
                    throw invalid("Duplicate metadata length");
                }
                metadataLength = parseNonNegativeInt(value, "metadata length");
            } else if (META_COUNT.equals(key)) {
                if (chunkCount != null) {
                    throw invalid("Duplicate metadata chunk count");
                }
                chunkCount = parseNonNegativeInt(value, "metadata chunk count");
            } else if (key.startsWith(META_CHUNK_PREFIX)) {
                int index = parseNonNegativeInt(key.substring(META_CHUNK_PREFIX.length()), "metadata chunk index");
                if (chunks.put(index, value) != null) {
                    throw invalid("Duplicate metadata chunk " + index);
                }
            } else {
                throw invalid("Unknown metadata key: " + key);
            }
        }
        if (metadataLength == null || chunkCount == null) {
            throw invalid("Incomplete metadata sheet");
        }
        if (metadataLength > MAX_BYTES) {
            throw invalid("Metadata length exceeds 10 MB limit");
        }
        int maxChunks = MAX_BYTES / (METADATA_CHUNK_SIZE - 1) + 1;
        if (chunkCount > maxChunks) {
            throw invalid("Metadata chunk count exceeds 10 MB limit");
        }
        if (chunks.size() != chunkCount) {
            throw invalid("Metadata chunk count mismatch");
        }
        if (chunkCount == 0) {
            if (metadataLength != 0) {
                throw invalid("Metadata length mismatch");
            }
            return "";
        }
        StringBuilder metadata = new StringBuilder(metadataLength);
        for (int i = 0; i < chunkCount; i++) {
            String chunk = chunks.get(i);
            if (chunk == null) {
                throw invalid("Missing metadata chunk " + i);
            }
            if (chunk.isEmpty() || chunk.length() > METADATA_CHUNK_SIZE) {
                throw invalid("Invalid metadata chunk length at " + i);
            }
            metadata.append(chunk);
        }
        if (metadata.length() != metadataLength) {
            throw invalid("Metadata length mismatch");
        }
        return metadata.toString();
    }

    private int parseNonNegativeInt(String value, String label) {
        try {
            int parsed = Integer.parseInt(value);
            if (parsed < 0) {
                throw invalid("Invalid " + label);
            }
            return parsed;
        } catch (NumberFormatException error) {
            throw invalid("Invalid " + label);
        }
    }

    private static boolean isLocked(ColumnSpec column, boolean existing) {
        return column.access() == Access.ALWAYS_READ_ONLY
            || (column.access() == Access.EXISTING_READ_ONLY && existing);
    }

    private static void writeText(org.apache.poi.ss.usermodel.Row row, int column, String value,
                                  CellStyle style) {
        Cell cell = row.createCell(column);
        cell.setCellStyle(style);
        cell.setCellValue(new XSSFRichTextString(value));
    }

    private static String readCell(Cell cell) {
        if (cell == null) {
            return "";
        }
        return switch (cell.getCellType()) {
            case STRING -> cell.getStringCellValue();
            case NUMERIC -> new DataFormatter(Locale.ROOT).formatCellValue(cell);
            case BOOLEAN -> cell.getBooleanCellValue() ? "TRUE" : "FALSE";
            case FORMULA -> "=" + cell.getCellFormula();
            case ERROR -> FormulaError.forInt(cell.getErrorCellValue()).getString();
            default -> "";
        };
    }

    private static Map<Sheet, SheetSpec> buildSpecMap() {
        EnumMap<Sheet, SheetSpec> map = new EnumMap<>(Sheet.class);
        for (SheetSpec spec : SHEET_SPECS) {
            map.put(spec.sheet(), spec);
        }
        return Collections.unmodifiableMap(map);
    }

    private static DatiException invalid(String message) {
        return new DatiException(ErrorCode.INVALID_PARAMETER, message);
    }

    private static List<String> splitMetadata(String metadata) {
        List<String> chunks = new ArrayList<>();
        int start = 0;
        while (start < metadata.length()) {
            int end = Math.min(metadata.length(), start + METADATA_CHUNK_SIZE);
            if (end < metadata.length()
                && Character.isHighSurrogate(metadata.charAt(end - 1))
                && Character.isLowSurrogate(metadata.charAt(end))) {
                end--;
            }
            chunks.add(metadata.substring(start, end));
            start = end;
        }
        return chunks;
    }

    private static String describe(Exception error) {
        String message = error.getMessage();
        return error.getClass().getSimpleName()
            + (message == null || message.isBlank() ? "" : ": " + message);
    }

    private enum Access {
        ALWAYS_READ_ONLY,
        EXISTING_READ_ONLY,
        EDITABLE
    }

    private record ColumnSpec(String key, String header, int width, Access access) {
    }

    private record SheetSpec(Sheet sheet, String sheetName, List<ColumnSpec> columns) {

        int rowIdColumn() {
            return columns.size();
        }

        boolean containsKey(String key) {
            for (ColumnSpec column : columns) {
                if (column.key().equals(key)) {
                    return true;
                }
            }
            return false;
        }
    }

    private record Instruction(String item, String description) {
    }

    private record Styles(XSSFCellStyle header, XSSFCellStyle readOnly, XSSFCellStyle editable) {
    }
}
