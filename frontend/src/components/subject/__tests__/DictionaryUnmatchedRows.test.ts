import { createSSRApp, h } from "vue";
import { renderToString } from "vue/server-renderer";
import { createI18n } from "vue-i18n";
import { describe, expect, it } from "vitest";
import type { UnmatchedDictionaryRow } from "~/api/assistant";
import en from "~/locales/en";
import zh from "~/locales/zh";
import DictionaryUnmatchedRows from "../DictionaryUnmatchedRows.vue";

const rows: UnmatchedDictionaryRow[] = [
  {
    sheet: "字段字典",
    row_number: 5,
    table_name: "t_typo",
    column_name: "id",
    reason: "TABLE_NOT_FOUND",
  },
  {
    sheet: "字段字典",
    row_number: 8,
    table_name: "",
    column_name: "FName",
    reason: "NAME_MISSING",
  },
];

async function render(items: UnmatchedDictionaryRow[], locale = "zh") {
  const app = createSSRApp({ render: () => h(DictionaryUnmatchedRows, { rows: items }) });
  app.use(createI18n({ legacy: false, locale, messages: { zh, en } }));
  const html = await renderToString(app);
  return html.replaceAll(/<!--.*?-->/g, "").replaceAll(/<[^>]+>/g, "|");
}

describe("unmatched dictionary rows", () => {
  it("lists the Excel row, what was filled in and why it has no column", async () => {
    const text = await render(rows);

    expect(text).toContain("有 2 行没有匹配到字段");
    expect(text).toMatch(/字段字典 第 5 行\|+t_typo\.id\|+所选主题中没有这张表/);
    expect(text).toMatch(/字段字典 第 8 行\|+FName\|+没有读到表名或字段名/);
  });

  it("is available in English", async () => {
    expect(await render(rows, "en")).toMatch(
      /字段字典 row 5\|+t_typo\.id\|+The selected subject has no such table/,
    );
  });

  it("renders nothing when every row matched", async () => {
    expect(await render([])).toBe("");
  });
});
