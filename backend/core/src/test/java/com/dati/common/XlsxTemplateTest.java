package com.dati.common;

import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("XlsxTemplate tests")
class XlsxTemplateTest {

    private static final List<XlsxTemplate.Column> COLUMNS = List.of(
        new XlsxTemplate.Column("名称", XlsxTemplate.Presence.REQUIRED, 20, "名称说明", "示例一"),
        new XlsxTemplate.Column("备注", XlsxTemplate.Presence.OPTIONAL, 30, "备注说明", "示例二"),
        new XlsxTemplate.Column("分组", XlsxTemplate.Presence.OPTIONAL, 18, "分组说明", "甲、乙")
    );

    private static final List<XlsxTemplate.Rule> RULES = List.of(
        new XlsxTemplate.Rule("填写方式", "每行填写一项，请勿合并单元格。"),
        new XlsxTemplate.Rule("行数上限", "每次最多 10 行。")
    );

    @Test
    @DisplayName("writes a marked header above text-formatted columns and a guide sheet")
    void writesDataAndGuideSheets() throws Exception {
        byte[] bytes = XlsxTemplate.write("数据", "说明", COLUMNS, RULES);

        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            assertThat(workbook.getNumberOfSheets()).isEqualTo(2);
            assertThat(workbook.getSheetName(0)).isEqualTo("数据");
            assertThat(workbook.getSheetName(1)).isEqualTo("说明");

            XSSFSheet data = workbook.getSheetAt(0);
            assertThat(data.getLastRowNum()).isZero();
            assertThat(data.getRow(0).getCell(0).getStringCellValue()).isEqualTo("名称（必填）");
            assertThat(data.getRow(0).getCell(1).getStringCellValue()).isEqualTo("备注（选填）");
            assertThat(data.getRow(0).getCell(2).getStringCellValue()).isEqualTo("分组（选填）");
            assertThat(data.getColumnWidth(0)).isEqualTo(20 * 256);
            assertThat(data.getColumnWidth(1)).isEqualTo(30 * 256);
            assertThat(data.getColumnWidth(2)).isEqualTo(18 * 256);
            for (int i = 0; i < COLUMNS.size(); i++) {
                assertThat(data.getColumnStyle(i).getDataFormatString()).isEqualTo("@");
            }
            assertThat(data.getPaneInformation().isFreezePane()).isTrue();

            XSSFSheet guide = workbook.getSheetAt(1);
            assertThat(guide.getRow(0).getCell(0).getStringCellValue()).isEqualTo("项目");
            assertThat(guide.getRow(0).getCell(1).getStringCellValue()).isEqualTo("是否必填");
            assertThat(guide.getRow(0).getCell(2).getStringCellValue()).isEqualTo("说明");
            assertThat(guide.getRow(0).getCell(3).getStringCellValue()).isEqualTo("示例");
            assertThat(guide.getRow(1).getCell(0).getStringCellValue()).isEqualTo("名称");
            assertThat(guide.getRow(1).getCell(1).getStringCellValue()).isEqualTo("必填");
            assertThat(guide.getRow(1).getCell(2).getStringCellValue()).isEqualTo("名称说明");
            assertThat(guide.getRow(1).getCell(3).getStringCellValue()).isEqualTo("示例一");
            assertThat(guide.getRow(2).getCell(1).getStringCellValue()).isEqualTo("选填");
            assertThat(guide.getRow(4).getCell(0).getStringCellValue()).isEqualTo("填写方式");
            assertThat(guide.getRow(4).getCell(2).getStringCellValue()).isEqualTo("每行填写一项，请勿合并单元格。");
            assertThat(guide.getRow(5).getCell(0).getStringCellValue()).isEqualTo("行数上限");
            assertThat(guide.getRow(5).getCell(2).getStringCellValue()).isEqualTo("每次最多 10 行。");
            assertThat(guide.getPaneInformation().isFreezePane()).isTrue();
        }
    }

    @Test
    @DisplayName("required and optional headers use different fill colours")
    void headerColoursFollowPresence() throws Exception {
        byte[] bytes = XlsxTemplate.write("数据", "说明", COLUMNS, RULES);

        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            XSSFSheet data = workbook.getSheetAt(0);
            CellStyle required = data.getRow(0).getCell(0).getCellStyle();
            CellStyle optional = data.getRow(0).getCell(1).getCellStyle();
            assertThat(required.getFillForegroundColor()).isEqualTo(IndexedColors.DARK_BLUE.getIndex());
            assertThat(optional.getFillForegroundColor()).isEqualTo(IndexedColors.GREY_50_PERCENT.getIndex());
            assertThat(((XSSFCellStyle) required).getFont().getBold()).isTrue();
        }
    }
}
