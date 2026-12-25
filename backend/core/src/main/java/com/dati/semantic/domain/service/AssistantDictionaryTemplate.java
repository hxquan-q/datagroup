package com.dati.semantic.domain.service;

import com.dati.common.XlsxTemplate;

import java.util.List;

/**
 * Writes the blank xlsx field dictionary that {@link AssistantDictionaryParser} reads back. The first sheet
 * holds only the header row to fill in below; the second explains each column with an example and carries no
 * table and column headers, so the parser skips it.
 */
final class AssistantDictionaryTemplate {

    static final String DATA_SHEET = "字段字典";
    static final String GUIDE_SHEET = "填写说明";

    private static final List<XlsxTemplate.Column> COLUMNS = List.of(
        new XlsxTemplate.Column("表名", XlsxTemplate.Presence.REQUIRED, 32,
            "数据库中的物理表名，与主题“表”列表里的名称一致，不带库名或 Schema。",
            "t_mes_pass_station"),
        new XlsxTemplate.Column("字段名", XlsxTemplate.Presence.REQUIRED, 28,
            "该表的物理字段名，每行填写一个字段。",
            "FResult"),
        new XlsxTemplate.Column("业务名称", XlsxTemplate.Presence.OPTIONAL, 24,
            "业务上对该字段的正式叫法，导入后保存为字段的别名。",
            "过站结果"),
        new XlsxTemplate.Column("描述", XlsxTemplate.Presence.OPTIONAL, 52,
            "字段的含义、单位和取值说明。平台已有描述时，采纳后会替换原描述。",
            "工序过站的判定结果：1 合格，0 不合格"),
        new XlsxTemplate.Column("别名", XlsxTemplate.Presence.OPTIONAL, 36,
            "其他常用叫法，多个用逗号或顿号分隔。采纳后追加，不影响已有别名。",
            "判定结果、良品标志")
    );

    private static final List<XlsxTemplate.Rule> RULES = List.of(
        new XlsxTemplate.Rule("留空", "留空的列保留平台原值；业务名称、描述、别名全部留空的行不会导入。"),
        new XlsxTemplate.Rule("表头", "可以调整列的顺序，请勿修改表头文字，也不要在表头上方插入行。"),
        new XlsxTemplate.Rule("单元格", "每行都要填写表名和字段名，请勿合并单元格或填写公式。"),
        new XlsxTemplate.Rule("名称核对", "表名或字段名对不上的行不会直接导入，生成草稿时会列出行号和原因。"),
        new XlsxTemplate.Rule("保存", "上传后先生成草稿，逐条采纳后才会保存到平台。"),
        new XlsxTemplate.Rule("适用范围", "本模板只维护字段。表说明、码值、术语和指标请在“业务工作簿”中导出后填写。")
    );

    private AssistantDictionaryTemplate() {
    }

    static byte[] write() {
        return XlsxTemplate.write(DATA_SHEET, GUIDE_SHEET, COLUMNS, RULES);
    }
}
