import { beforeEach, describe, expect, it, vi } from "vitest";
import type { AssistantCell, AssistantResult } from "~/api/assistantChat";
import { parseExactJson } from "~/utils/decimal";
import { downloadBlob, downloadUrl } from "~/utils/download";
import {
  downloadQueryResultChart,
  downloadQueryResultCsv,
  queryResultToCsv,
  queryResultToTsv,
} from "../queryResultExport";

vi.mock("~/utils/download", () => ({ downloadBlob: vi.fn(), downloadUrl: vi.fn() }));

const table = { columns: ["line"], rows: [["L1"]], truncated: false, row_filtered: false };
const metricResult: AssistantResult = { ...table, kind: "metric", sql_evidence: null };
const sqlResult: AssistantResult = {
  ...table,
  kind: "sql",
  evidence: null,
  sql_evidence: {
    sql: "SELECT line FROM output",
    data_source_name: "MES",
    tables: ["output"],
    executed_at: "2026-01-02T03:04:05Z",
    row_limit: 200,
    service_version: 4,
    join_check: "not_needed",
  },
};

describe("query result export names", () => {
  beforeEach(() => vi.clearAllMocks());

  it.each([
    [metricResult, "metric-query"],
    [sqlResult, "ad-hoc-query"],
  ])("names the CSV and chart files after the kind of query: %#", (result, name) => {
    downloadQueryResultCsv(result);
    downloadQueryResultChart(result, "data:image/png;base64,");
    expect(vi.mocked(downloadBlob).mock.calls[0]?.[1]).toMatch(
      new RegExp(`^${name}-\\d{4}-[\\dTZ-]+\\.csv$`),
    );
    expect(vi.mocked(downloadUrl).mock.calls[0]?.[1]).toMatch(
      new RegExp(`^${name}-chart-\\d{4}-[\\dTZ-]+\\.png$`),
    );
  });
});

describe("query result CSV export", () => {
  it("writes UTF-8 CSV with headers, quoting, nulls, and typed values", () => {
    const csv = queryResultToCsv({
      columns: ["id", "名称", "note", "active", "score"],
      rows: [
        ["001", "商品,一", "multi\nline", true, 98.5],
        ["002", "第二行", null, false, -3],
      ],
    });

    expect(csv.startsWith("\uFEFFid,名称,note,active,score\r\n")).toBe(true);
    expect(csv).toContain('001,"商品,一","multi\nline",true,98.5');
    expect(csv).toContain("002,第二行,,false,-3");
  });

  it("escapes quotes and protects text cells from spreadsheet formula execution", () => {
    const csv = queryResultToCsv({
      columns: ["note"],
      rows: [['=HYPERLINK("https://invalid")'], ["+cmd"], ['say "hello"'], ["abc;=cmd"]],
    });

    const lines = csv.split("\r\n");
    expect(lines[1]).toBe(`"'=HYPERLINK(""https://invalid"")"`);
    expect(lines[2]).toBe("'+cmd");
    expect(lines[3]).toBe('"say ""hello"""');
    expect(lines[4]).toBe('"abc;=cmd"');
  });
});

describe("query result table copy", () => {
  it("writes tab-separated raw values with headers in the given order", () => {
    expect(
      queryResultToTsv({
        columns: ["id", "amount"],
        rows: [
          ["002", 1234.5],
          ["001", null],
          ["", 0],
        ],
      }),
    ).toBe("id\tamount\n002\t1234.5\n001\t\n\t0");
  });

  it("keeps tabs, line breaks and quotes inside their cell and guards formulas", () => {
    const text = queryResultToTsv({
      columns: ["a\tb", "=x"],
      rows: [
        ["one\ttwo", "line\r\nbreak"],
        ['"quoted', '=HYPERLINK("x")'],
        ["+cmd", "@cmd"],
      ],
    });
    expect(text).toBe(
      [
        '"a\tb"\t\'=x',
        '"one\ttwo"\t"line\r\nbreak"',
        `"""quoted"\t"'=HYPERLINK(""x"")"`,
        "'+cmd\t'@cmd",
      ].join("\n"),
    );
  });

  it("does not turn negative numbers returned as text into guarded text", () => {
    const result = { columns: ["n"], rows: [["-12.50"], ["-1+2"]] };
    expect(queryResultToTsv(result)).toBe("n\n-12.50\n'-1+2");
    expect(queryResultToCsv(result)).toBe("\uFEFFn\r\n-12.50\r\n'-1+2");
  });

  it("exports the exact digits of numbers a double would round", () => {
    const result = parseExactJson<{ columns: string[]; rows: AssistantCell[][] }>(
      '{"columns":["id"],"rows":[[9007199254740993],[-9007199254740993]]}',
    );
    expect(queryResultToTsv(result)).toBe("id\n9007199254740993\n-9007199254740993");
    expect(queryResultToCsv(result)).toBe("\uFEFFid\r\n9007199254740993\r\n-9007199254740993");
  });
});
