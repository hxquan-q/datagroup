import { describe, expect, it } from "vitest";
import { queryResultToCsv } from "../queryResultExport";

describe("query result CSV export", () => {
  it("writes UTF-8 CSV with headers, quoting, nulls, and typed values", () => {
    const csv = queryResultToCsv({
      columns: ["id", "名称", "note", "active", "score"],
      rows: [
        ["001", "商品,一", "multi\nline", true, 98.5],
        ["002", "第二行", null, false, -3],
      ],
      truncated: false,
      row_filtered: false,
    });

    expect(csv.startsWith("\uFEFFid,名称,note,active,score\r\n")).toBe(true);
    expect(csv).toContain('001,"商品,一","multi\nline",true,98.5');
    expect(csv).toContain("002,第二行,,false,-3");
  });

  it("escapes quotes and protects text cells from spreadsheet formula execution", () => {
    const csv = queryResultToCsv({
      columns: ["note"],
      rows: [['=HYPERLINK("https://invalid")'], ["+cmd"], ['say "hello"'], ["abc;=cmd"]],
      truncated: false,
      row_filtered: false,
    });

    const lines = csv.split("\r\n");
    expect(lines[1]).toBe(`"'=HYPERLINK(""https://invalid"")"`);
    expect(lines[2]).toBe("'+cmd");
    expect(lines[3]).toBe('"say ""hello"""');
    expect(lines[4]).toBe('"abc;=cmd"');
  });
});
