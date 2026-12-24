package com.dati.semantic.domain.service;

import com.dati.semantic.domain.service.AssistantDictionaryParser.DictionaryRow;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("AssistantDictionaryParser tests")
class AssistantDictionaryParserTest {

    private final AssistantDictionaryParser parser = new AssistantDictionaryParser();

    @Test
    @DisplayName("headers match with or without a required or optional marker")
    void parsesMarkedHeaders() throws Exception {
        byte[] xlsx = xlsx("dict",
            new String[]{"表名（必填）", "字段名 (必填)", "业务名称（选填）", "描述", "别名（选填）", "描述（旧）"},
            new String[]{"t_order", "FStatus", "订单状态", "当前状态", "状态", "ignored"});

        assertThat(parser.parse(xlsx)).containsExactly(
            new DictionaryRow("dict", 2, "t_order", "FStatus", "订单状态", "当前状态", "状态"));
    }

    @Test
    @DisplayName("a row with content but no readable names is kept, an entirely empty row is not")
    void keepsRowsWithoutNames() throws Exception {
        byte[] xlsx = xlsx("dict",
            new String[]{"表名", "字段名", "业务名称", "描述", "别名"},
            new String[]{"", "", "", "", ""},
            new String[]{"", "", "", "当前状态", ""});

        assertThat(parser.parse(xlsx)).containsExactly(new DictionaryRow("dict", 3, "", "", "", "当前状态", ""));
    }

    private static byte[] xlsx(String sheetName, String[]... rows) throws Exception {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet(sheetName);
            for (int r = 0; r < rows.length; r++) {
                var row = sheet.createRow(r);
                for (int c = 0; c < rows[r].length; c++) {
                    row.createCell(c).setCellValue(rows[r][c]);
                }
            }
            workbook.write(out);
            return out.toByteArray();
        }
    }
}
