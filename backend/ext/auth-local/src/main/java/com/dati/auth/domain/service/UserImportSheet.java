package com.dati.auth.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.XlsxTemplate;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.NumberToTextConverter;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.i18n.LocaleContextHolder;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Builds the user import template and reads uploaded workbooks. This is the boundary for untrusted
 * input: file size, decompressed archive size, entry count and data row count are capped, hidden
 * sheets are skipped, and only text and numeric cells are read. Formula results are never evaluated,
 * macros are never executed and external links are never followed; every other cell type reads as
 * empty.
 */
public final class UserImportSheet {

    static final int MAX_ROWS = 500;
    static final int MAX_FILE_BYTES = 10 * 1024 * 1024;
    static final int MAX_UNCOMPRESSED_BYTES = 20 * 1024 * 1024;
    static final int MAX_ZIP_ENTRIES = 256;
    static final String DATA_SHEET = "人员导入";
    static final String GUIDE_SHEET = "填写说明";

    private static final Logger log = LoggerFactory.getLogger(UserImportSheet.class);
    private static final String READABLE_XLSX = "Import file is not a readable xlsx workbook";

    enum Field {
        DISPLAY_NAME("姓名"),
        LOGIN_NAME("登录名"),
        PASSWORD("初始密码"),
        DEPT("部门"),
        ORG("组织"),
        ROLE("角色"),
        GROUPS("用户组");

        private final String label;

        Field(String label) {
            this.label = label;
        }

        String label() {
            return label;
        }
    }

    private static final List<XlsxTemplate.Column> COLUMNS = List.of(
        new XlsxTemplate.Column(Field.DISPLAY_NAME.label(), XlsxTemplate.Presence.REQUIRED, 20,
            "员工姓名，最多 64 个字符。", "张三"),
        new XlsxTemplate.Column(Field.LOGIN_NAME.label(), XlsxTemplate.Presence.REQUIRED, 24,
            "登录账号，不区分大小写，最多 64 个字符；已设为文本格式，请勿改成数字格式。", "zhangsan"),
        new XlsxTemplate.Column(Field.PASSWORD.label(), XlsxTemplate.Presence.REQUIRED, 24,
            "至少 8 个字符、按 UTF-8 不超过 72 个字节；已设为文本格式，请勿改成数字格式。首尾空格会被忽略。",
            "InitPass123"),
        new XlsxTemplate.Column(Field.DEPT.label(), XlsxTemplate.Presence.OPTIONAL, 20,
            "部门名称，最多 1024 个字符，保存为用户属性“部门”（dept）。", "生产部"),
        new XlsxTemplate.Column(Field.ORG.label(), XlsxTemplate.Presence.OPTIONAL, 20,
            "组织名称，最多 1024 个字符，保存为用户属性“组织”（org）。", "一厂"),
        new XlsxTemplate.Column(Field.ROLE.label(), XlsxTemplate.Presence.OPTIONAL, 14,
            "ADMIN 或 USER；留空为普通用户（USER）。", "USER"),
        new XlsxTemplate.Column(Field.GROUPS.label(), XlsxTemplate.Presence.OPTIONAL, 30,
            "已存在用户组的名称，多个用顿号或逗号分隔；不存在的用户组会使该行报错。", "质量部、值班组")
    );

    private static final List<XlsxTemplate.Rule> RULES = List.of(
        new XlsxTemplate.Rule("首次登录", "导入的账号初始状态为启用，角色按文件填写（留空为普通用户），导入的账号首次登录须改密。"),
        new XlsxTemplate.Rule("前导零", "登录名和初始密码两列已设为文本格式；数字格式的登录名或初始密码会报错，不会按文本使用。"),
        new XlsxTemplate.Rule("空白与空格", "各列首尾的空格会被去掉；完全空白的行会被跳过。"),
        new XlsxTemplate.Rule("行数上限", "每个文件最多 500 行数据；超过时整批不会导入。"),
        new XlsxTemplate.Rule("用户组",
            "用户组必须已经存在，导入不会自动创建用户组；内置的“全员”不能填写（全员不需要添加成员）。"),
        new XlsxTemplate.Rule("导入范围",
            "导入只新建账号，不修改已有账号；登录名已存在或文件内重复的行会报错，任何一行有错整批都不会导入。"),
        new XlsxTemplate.Rule("表头",
            "可以调整列的顺序，请勿修改表头文字，也不要在表头上方插入行；请勿合并单元格或填写公式、宏、外部链接。"),
        new XlsxTemplate.Rule("本地文件", "导入完成后请删除或妥善保管含初始密码的本地文件。")
    );

    private static final Map<String, Field> HEADER_FIELDS = Map.of(
        Field.DISPLAY_NAME.label(), Field.DISPLAY_NAME,
        Field.LOGIN_NAME.label(), Field.LOGIN_NAME,
        Field.PASSWORD.label(), Field.PASSWORD,
        Field.DEPT.label(), Field.DEPT,
        Field.ORG.label(), Field.ORG,
        Field.ROLE.label(), Field.ROLE,
        Field.GROUPS.label(), Field.GROUPS);

    private static final List<Field> REQUIRED_FIELDS = List.of(Field.DISPLAY_NAME, Field.LOGIN_NAME, Field.PASSWORD);

    record RawCell(String text, boolean numeric) {
        static final RawCell EMPTY = new RawCell("", false);
    }

    record RawRow(int rowNumber, RawCell displayName, RawCell loginName, RawCell password, RawCell dept,
                  RawCell org, RawCell role, RawCell groups) {
    }

    record RawSheet(String sheetName, List<RawRow> rows) {
    }

    private UserImportSheet() {
    }

    static byte[] template() {
        return XlsxTemplate.write(DATA_SHEET, GUIDE_SHEET, COLUMNS, RULES);
    }

    static RawSheet read(byte[] content) {
        validateArchive(content);
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(content))) {
            return readWorkbook(workbook);
        } catch (DatiException error) {
            throw error;
        } catch (IOException | RuntimeException error) {
            throw unreadable(error);
        }
    }

    private static void validateArchive(byte[] content) {
        if (content == null || content.length == 0) {
            throw invalid(message("导入文件为空", "Import file is empty"));
        }
        if (content.length > MAX_FILE_BYTES) {
            throw invalid(message("导入文件超过 10 MB", "Import file exceeds 10 MB"));
        }
        int entries = 0;
        long total = 0;
        byte[] buffer = new byte[8192];
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(content))) {
            while (zip.getNextEntry() != null) {
                entries++;
                if (entries > MAX_ZIP_ENTRIES) {
                    throw invalid(message("导入文件包含的压缩条目过多", "Import file contains too many archive entries"));
                }
                int read;
                while ((read = zip.read(buffer)) != -1) {
                    total += read;
                    if (total > MAX_UNCOMPRESSED_BYTES) {
                        throw invalid(message("导入文件解压后超过允许的大小",
                            "Import file expands beyond the allowed size"));
                    }
                }
            }
        } catch (IOException error) {
            throw unreadable(error);
        }
        if (entries == 0) {
            throw invalid(message("导入文件不是可读取的 xlsx 工作簿", READABLE_XLSX));
        }
    }

    private static RawSheet readWorkbook(XSSFWorkbook workbook) {
        for (int index = 0; index < workbook.getNumberOfSheets(); index++) {
            if (workbook.isSheetHidden(index) || workbook.isSheetVeryHidden(index)) {
                continue;
            }
            Sheet sheet = workbook.getSheetAt(index);
            Row headerRow = sheet.getRow(0);
            if (headerRow == null) {
                continue;
            }
            Map<Field, Integer> columns = mapHeader(headerRow);
            if (!columns.containsKey(Field.DISPLAY_NAME) && !columns.containsKey(Field.LOGIN_NAME)
                    && !columns.containsKey(Field.PASSWORD)) {
                continue;
            }
            requireHeaders(columns);
            return new RawSheet(sheet.getSheetName(), readRows(sheet, columns));
        }
        throw invalid(message(
            "未找到导入数据页：请在任意可见工作表的第一行保留“姓名”“登录名”“初始密码”表头",
            "No worksheet has the user import header row; keep 姓名, 登录名 and 初始密码 on the first row of a visible sheet"));
    }

    private static Map<Field, Integer> mapHeader(Row header) {
        Map<Field, Integer> columns = new EnumMap<>(Field.class);
        for (Cell cell : header) {
            if (cell.getCellType() != CellType.STRING) {
                continue;
            }
            String label = cell.getStringCellValue().trim().replaceFirst("\\s*[（(](必填|选填)[）)]$", "");
            Field field = HEADER_FIELDS.get(label);
            if (field == null) {
                continue;
            }
            if (columns.putIfAbsent(field, cell.getColumnIndex()) != null) {
                throw invalid(message("表头重复：" + field.label(), "Duplicate column header: " + field.label()));
            }
        }
        return columns;
    }

    private static void requireHeaders(Map<Field, Integer> columns) {
        for (Field field : REQUIRED_FIELDS) {
            if (!columns.containsKey(field)) {
                throw invalid(message("缺少必填列：" + field.label(), "Missing required column: " + field.label()));
            }
        }
    }

    private static List<RawRow> readRows(Sheet sheet, Map<Field, Integer> columns) {
        List<RawRow> rows = new ArrayList<>();
        int lastRow = sheet.getLastRowNum();
        for (int r = 1; r <= lastRow; r++) {
            Row row = sheet.getRow(r);
            if (row == null || !rowHasContent(row, columns)) {
                continue;
            }
            RawCell[] cells = new RawCell[Field.values().length];
            for (Field field : Field.values()) {
                cells[field.ordinal()] = readCell(row, field, columns.get(field));
            }
            rows.add(new RawRow(r + 1,
                cells[Field.DISPLAY_NAME.ordinal()],
                cells[Field.LOGIN_NAME.ordinal()],
                cells[Field.PASSWORD.ordinal()],
                cells[Field.DEPT.ordinal()],
                cells[Field.ORG.ordinal()],
                cells[Field.ROLE.ordinal()],
                cells[Field.GROUPS.ordinal()]));
            if (rows.size() > MAX_ROWS) {
                throw invalid(message("导入文件超过 500 行上限", "Import file exceeds the 500-row limit"));
            }
        }
        return rows;
    }

    private static boolean rowHasContent(Row row, Map<Field, Integer> columns) {
        for (Integer column : columns.values()) {
            Cell cell = row.getCell(column);
            if (cell == null) {
                continue;
            }
            switch (cell.getCellType()) {
                case STRING -> {
                    if (!cell.getStringCellValue().trim().isEmpty()) {
                        return true;
                    }
                }
                case NUMERIC, BOOLEAN, ERROR, FORMULA -> {
                    return true;
                }
                default -> {
                }
            }
        }
        return false;
    }

    private static RawCell readCell(Row row, Field field, Integer column) {
        if (column == null) {
            return RawCell.EMPTY;
        }
        Cell cell = row.getCell(column);
        if (cell == null) {
            return RawCell.EMPTY;
        }
        return switch (cell.getCellType()) {
            case STRING -> new RawCell(cell.getStringCellValue().trim(), false);
            case NUMERIC -> field == Field.LOGIN_NAME || field == Field.PASSWORD
                ? new RawCell("", true)
                : new RawCell(NumberToTextConverter.toText(cell.getNumericCellValue()), true);
            default -> RawCell.EMPTY;
        };
    }

    public static String message(String chinese, String english) {
        Locale locale = LocaleContextHolder.getLocale();
        return locale != null && "zh".equalsIgnoreCase(locale.getLanguage()) ? chinese : english;
    }

    private static DatiException unreadable(Exception error) {
        log.debug("Failed to read user import workbook ({}): {}", error.getClass().getName(), error.getMessage());
        return invalid(message("导入文件不是可读取的 xlsx 工作簿", READABLE_XLSX));
    }

    private static DatiException invalid(String detail) {
        return new DatiException(ErrorCode.INVALID_PARAMETER, detail);
    }
}
