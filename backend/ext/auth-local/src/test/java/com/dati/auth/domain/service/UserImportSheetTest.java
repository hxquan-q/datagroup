package com.dati.auth.domain.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.FormulaError;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.context.i18n.LocaleContextHolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("UserImportSheet tests")
class UserImportSheetTest {

    private static final String[] TEMPLATE_HEADERS = {
        "姓名（必填）", "登录名（必填）", "初始密码（必填）", "部门（选填）", "组织（选填）", "角色（选填）", "用户组（选填）"
    };

    @BeforeEach
    void englishLocale() {
        LocaleContextHolder.setLocale(Locale.ENGLISH);
    }

    @AfterEach
    void clearLocale() {
        LocaleContextHolder.resetLocaleContext();
    }

    @Test
    @DisplayName("the template carries the seven documented columns, text formats and the first-login notice")
    void templateCarriesColumnsAndGuide() throws Exception {
        byte[] bytes = UserImportSheet.template();

        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            assertThat(workbook.getSheetName(0)).isEqualTo("人员导入");
            assertThat(workbook.getSheetName(1)).isEqualTo("填写说明");
            Sheet data = workbook.getSheetAt(0);
            assertThat(data.getLastRowNum()).isZero();
            for (int i = 0; i < TEMPLATE_HEADERS.length; i++) {
                assertThat(data.getRow(0).getCell(i).getStringCellValue()).isEqualTo(TEMPLATE_HEADERS[i]);
                assertThat(data.getColumnStyle(i).getDataFormatString()).isEqualTo("@");
            }
            String guide = sheetText(workbook.getSheetAt(1));
            assertThat(guide).contains("导入的账号首次登录须改密");
            assertThat(guide).contains("500 行");
            assertThat(guide).contains("不会自动创建用户组");
            assertThat(guide).contains("内置的“全员”不能填写（全员不需要添加成员）");
            assertThat(guide).doesNotContain("不用填写");
            assertThat(guide).contains("首尾空格会被忽略");
            assertThat(guide).contains("ADMIN").contains("USER");
        }
    }

    @Test
    @DisplayName("rows are located by header text regardless of column order and row numbers start at the sheet row")
    void rowsAreLocatedByHeader() throws Exception {
        byte[] bytes = workbook(sheet -> {
            writeRow(sheet, 0, "用户组", "初始密码", "姓名", "角色", "登录名", "备注", "部门", "组织");
            writeRow(sheet, 1, "质量部", "  Secret001  ", "  张三 ", "admin", " ZhangSan ", "ignored", "生产部", "一厂");
            writeRow(sheet, 3, "", "Secret002", "李四", "", "lisi", "", "", "");
        });

        UserImportSheet.RawSheet parsed = UserImportSheet.read(bytes);

        assertThat(parsed.sheetName()).isEqualTo("人员导入");
        assertThat(parsed.rows()).hasSize(2);
        UserImportSheet.RawRow first = parsed.rows().get(0);
        assertThat(first.rowNumber()).isEqualTo(2);
        assertThat(first.displayName().text()).isEqualTo("张三");
        assertThat(first.loginName().text()).isEqualTo("ZhangSan");
        assertThat(first.password().text()).isEqualTo("Secret001");
        assertThat(first.role().text()).isEqualTo("admin");
        assertThat(first.groups().text()).isEqualTo("质量部");
        assertThat(first.dept().text()).isEqualTo("生产部");
        assertThat(first.org().text()).isEqualTo("一厂");
        UserImportSheet.RawRow second = parsed.rows().get(1);
        assertThat(second.rowNumber()).isEqualTo(4);
        assertThat(second.loginName().text()).isEqualTo("lisi");
        assertThat(second.groups().text()).isEmpty();
    }

    @Test
    @DisplayName("headers without required or optional markers are accepted and unknown columns are ignored")
    void headersWithoutMarkersAndUnknownColumns() throws Exception {
        byte[] bytes = workbook(sheet -> {
            writeRow(sheet, 0, "姓名", "登录名", "初始密码", "备注");
            writeRow(sheet, 1, "张三", "zhangsan", "Secret001", "备注内容");
            writeRow(sheet, 2, "", "", "", "only unknown column");
        });

        UserImportSheet.RawSheet parsed = UserImportSheet.read(bytes);

        assertThat(parsed.rows()).hasSize(1);
        assertThat(parsed.rows().get(0).displayName().text()).isEqualTo("张三");
        assertThat(parsed.rows().get(0).loginName().text()).isEqualTo("zhangsan");
        assertThat(parsed.rows().get(0).password().text()).isEqualTo("Secret001");
        assertThat(parsed.rows().get(0).groups().text()).isEmpty();
    }

    @Test
    @DisplayName("login and password keep leading zeros as text and mark numeric cells without converting them")
    void numericAndTextCellsAreDistinguished() throws Exception {
        byte[] bytes = workbook(sheet -> {
            writeRow(sheet, 0, TEMPLATE_HEADERS);
            Row textRow = sheet.createRow(1);
            setText(textRow, 0, "张三");
            setText(textRow, 1, "001234");
            setText(textRow, 2, "00012345");
            setText(textRow, 3, "101");
            setText(textRow, 4, "一厂");
            setText(textRow, 5, "USER");
            setText(textRow, 6, "质量部");
            Row numericRow = sheet.createRow(2);
            setText(numericRow, 0, "李四");
            numericRow.createCell(1).setCellValue(1234);
            numericRow.createCell(2).setCellValue(12345678);
            numericRow.createCell(3).setCellValue(101);
            numericRow.createCell(4).setCellValue(7);
            setText(numericRow, 5, "USER");
            setText(numericRow, 6, "");
        });

        UserImportSheet.RawSheet parsed = UserImportSheet.read(bytes);

        UserImportSheet.RawRow text = parsed.rows().get(0);
        assertThat(text.loginName()).isEqualTo(new UserImportSheet.RawCell("001234", false));
        assertThat(text.password()).isEqualTo(new UserImportSheet.RawCell("00012345", false));
        assertThat(text.dept()).isEqualTo(new UserImportSheet.RawCell("101", false));

        UserImportSheet.RawRow numeric = parsed.rows().get(1);
        assertThat(numeric.loginName()).isEqualTo(new UserImportSheet.RawCell("", true));
        assertThat(numeric.password()).isEqualTo(new UserImportSheet.RawCell("", true));
        assertThat(numeric.dept()).isEqualTo(new UserImportSheet.RawCell("101", true));
        assertThat(numeric.org()).isEqualTo(new UserImportSheet.RawCell("7", true));
    }

    @Test
    @DisplayName("formulas, booleans and error cells are never read")
    void formulasAndOtherCellTypesAreIgnored() throws Exception {
        byte[] bytes = workbookWith(workbook -> {
            Sheet sheet = workbook.createSheet("人员导入");
            writeRow(sheet, 0, TEMPLATE_HEADERS);
            Row row = sheet.createRow(1);
            setText(row, 0, "张三");
            row.createCell(1).setCellFormula("\"012345\"");
            row.createCell(2).setCellFormula("\"FormulaPass1\"");
            row.createCell(3).setCellFormula("2+3");
            row.createCell(4).setCellValue(true);
            row.createCell(5).setCellErrorValue(FormulaError.DIV0.getCode());
            setText(row, 6, "质量部");
            workbook.getCreationHelper().createFormulaEvaluator().evaluateAll();
        });

        UserImportSheet.RawSheet parsed = UserImportSheet.read(bytes);

        UserImportSheet.RawRow row = parsed.rows().get(0);
        assertThat(row.displayName()).isEqualTo(new UserImportSheet.RawCell("张三", false));
        assertThat(row.loginName()).isEqualTo(new UserImportSheet.RawCell("", false));
        assertThat(row.password()).isEqualTo(new UserImportSheet.RawCell("", false));
        assertThat(row.dept()).isEqualTo(new UserImportSheet.RawCell("", false));
        assertThat(row.org()).isEqualTo(new UserImportSheet.RawCell("", false));
        assertThat(row.role()).isEqualTo(new UserImportSheet.RawCell("", false));
        assertThat(row.groups()).isEqualTo(new UserImportSheet.RawCell("质量部", false));
    }

    @Test
    @DisplayName("accepts exactly 500 data rows and rejects 501")
    void enforcesFiveHundredRowLimit() throws Exception {
        byte[] fiveHundred = workbook(sheet -> {
            writeRow(sheet, 0, TEMPLATE_HEADERS);
            for (int i = 1; i <= 500; i++) {
                writeRow(sheet, i, "姓名" + i, "login" + i, "SecretPass" + i, "", "", "", "");
            }
        });
        UserImportSheet.RawSheet parsed = UserImportSheet.read(fiveHundred);
        assertThat(parsed.rows()).hasSize(500);
        assertThat(parsed.rows().get(499).rowNumber()).isEqualTo(501);

        byte[] fiveHundredOne = workbook(sheet -> {
            writeRow(sheet, 0, TEMPLATE_HEADERS);
            for (int i = 1; i <= 501; i++) {
                writeRow(sheet, i, "姓名" + i, "login" + i, "SecretPass" + i, "", "", "", "");
            }
        });
        LocaleContextHolder.setLocale(Locale.SIMPLIFIED_CHINESE);
        assertInvalidFile(fiveHundredOne, "500 行");
    }

    @Test
    @DisplayName("a hidden data sheet is not read")
    void hiddenDataSheetIsIgnored() throws Exception {
        byte[] bytes = workbookWith(workbook -> {
            Sheet sheet = workbook.createSheet("人员导入");
            writeRow(sheet, 0, TEMPLATE_HEADERS);
            writeRow(sheet, 1, "张三", "zhangsan", "Secret001", "", "", "", "");
            workbook.setSheetHidden(0, true);
        });

        assertInvalidFile(bytes, "No worksheet");
    }

    @Test
    @DisplayName("rejects a missing required header, a duplicate header and a header row below the first row")
    void rejectsUnusableHeaders() throws Exception {
        byte[] missing = workbook(sheet -> {
            writeRow(sheet, 0, "姓名（必填）", "登录名（必填）", "部门（选填）");
            writeRow(sheet, 1, "张三", "zhangsan", "生产部");
        });
        assertInvalidFile(missing, "初始密码");

        byte[] duplicate = workbook(sheet -> {
            writeRow(sheet, 0, "姓名", "登录名", "初始密码", "登录名（必填）");
            writeRow(sheet, 1, "张三", "zhangsan", "Secret001", "other");
        });
        assertInvalidFile(duplicate, "登录名");

        byte[] moved = workbook(sheet -> {
            writeRow(sheet, 0, "说明文字");
            writeRow(sheet, 1, "姓名", "登录名", "初始密码");
            writeRow(sheet, 2, "张三", "zhangsan", "Secret001");
        });
        assertInvalidFile(moved, "No worksheet");
    }

    @Test
    @DisplayName("rejects empty, oversized and non-xlsx input at the boundary")
    void rejectsEmptyOversizedAndBrokenFiles() throws Exception {
        assertInvalidFile(new byte[0], "empty");
        assertInvalidFile("name,login\nx,y\n".getBytes(StandardCharsets.UTF_8), "xlsx");
        assertInvalidFile(new byte[UserImportSheet.MAX_FILE_BYTES + 1], "10 MB");

        byte[] template = UserImportSheet.template();
        byte[] truncated = new byte[template.length / 2];
        System.arraycopy(template, 0, truncated, 0, truncated.length);
        assertInvalidFile(truncated, "xlsx");

        byte[] plainZip = zipEntries(1, 8);
        assertInvalidFile(plainZip, "xlsx");
    }

    @Test
    @DisplayName("rejects archives that expand beyond the allowed size or hold too many entries")
    void rejectsZipBombAndManyEntries() throws Exception {
        ByteArrayOutputStream bombOut = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bombOut)) {
            zip.putNextEntry(new ZipEntry("[Content_Types].xml"));
            byte[] chunk = new byte[1024 * 1024];
            for (int i = 0; i < 21; i++) {
                zip.write(chunk);
            }
            zip.closeEntry();
        }
        assertInvalidFile(bombOut.toByteArray(), "expands");

        byte[] manyEntries = zipEntries(UserImportSheet.MAX_ZIP_ENTRIES + 1, 64);
        assertInvalidFile(manyEntries, "entries");
    }

    @Test
    @DisplayName("an unreadable workbook logs the underlying exception type and message at debug")
    void unreadableWorkbookLogsUnderlyingException() throws Exception {
        byte[] template = UserImportSheet.template();
        byte[] truncated = new byte[template.length / 2];
        System.arraycopy(template, 0, truncated, 0, truncated.length);
        Logger logger = (Logger) LoggerFactory.getLogger(UserImportSheet.class);
        Level previous = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.DEBUG);
        try {
            assertInvalidFile(truncated, "xlsx");
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(previous);
            appender.stop();
        }

        assertThat(appender.list).anySatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.DEBUG);
            assertThat(event.getFormattedMessage()).contains("Failed to read user import workbook")
                .containsPattern("\\([\\w.$]+\\): ");
        });
    }

    private static void assertInvalidFile(byte[] bytes, String messagePart) {
        assertThatThrownBy(() -> UserImportSheet.read(bytes))
            .isInstanceOfSatisfying(DatiException.class, error -> {
                assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);
                assertThat(error.getStatus()).isEqualTo(400);
                assertThat(error.getMessage()).contains(messagePart);
            });
    }

    private static byte[] zipEntries(int count, int bytesPerEntry) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            byte[] data = new byte[bytesPerEntry];
            for (int i = 0; i < count; i++) {
                zip.putNextEntry(new ZipEntry("entry-" + i + ".bin"));
                zip.write(data);
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }

    private static byte[] workbook(Consumer<Sheet> fill) throws Exception {
        return workbookWith(workbook -> fill.accept(workbook.createSheet("人员导入")));
    }

    private static byte[] workbookWith(Consumer<XSSFWorkbook> fill) throws Exception {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            fill.accept(workbook);
            workbook.write(out);
            return out.toByteArray();
        }
    }

    private static void writeRow(Sheet sheet, int index, String... values) {
        Row row = sheet.createRow(index);
        for (int i = 0; i < values.length; i++) {
            writeRowValue(row, i, values[i]);
        }
    }

    private static void writeRowValue(Row row, int column, String value) {
        if (value == null || value.isEmpty()) {
            return;
        }
        row.createCell(column).setCellValue(value);
    }

    private static void setText(Row row, int column, String value) {
        row.createCell(column).setCellValue(value);
    }

    private static String sheetText(Sheet sheet) {
        StringBuilder text = new StringBuilder();
        for (Row row : sheet) {
            for (Cell cell : row) {
                if (cell.getCellType() == org.apache.poi.ss.usermodel.CellType.STRING) {
                    text.append(cell.getStringCellValue()).append('\n');
                }
            }
        }
        return text.toString();
    }
}
