package com.dati.semantic.domain.service;

import com.dati.semantic.domain.service.AssistantDictionaryParser.DictionaryRow;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("AssistantDictionaryTemplate tests")
class AssistantDictionaryTemplateTest {

    private final AssistantDictionaryParser parser = new AssistantDictionaryParser();

    @Test
    @DisplayName("the untouched template carries no importable rows")
    void blankTemplateHasNoRows() {
        assertThat(parser.parse(AssistantDictionaryTemplate.write())).isEmpty();
    }

    @Test
    @DisplayName("a filled template is read back column by column")
    void filledTemplateRoundTrips() throws Exception {
        byte[] filled;
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(AssistantDictionaryTemplate.write()));
             var output = new ByteArrayOutputStream()) {
            var row = workbook.getSheetAt(0).createRow(1);
            String[] values = {"t_mes_pass_station", "FResult", "过站结果", "1 合格，0 不合格", "判定结果、良品标志"};
            for (int i = 0; i < values.length; i++) {
                row.createCell(i).setCellValue(values[i]);
            }
            workbook.write(output);
            filled = output.toByteArray();
        }

        assertThat(parser.parse(filled)).containsExactly(new DictionaryRow("字段字典", 2, "t_mes_pass_station",
            "FResult", "过站结果", "1 合格，0 不合格", "判定结果、良品标志"));
    }

    @Test
    @DisplayName("cells to fill in are formatted as text so typed codes keep their leading zeros")
    void dataColumnsAreText() throws Exception {
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(AssistantDictionaryTemplate.write()))) {
            var sheet = workbook.getSheetAt(0);
            for (int i = 0; i < sheet.getRow(0).getLastCellNum(); i++) {
                assertThat(sheet.getColumnStyle(i).getDataFormatString()).isEqualTo("@");
            }
        }
    }
}
