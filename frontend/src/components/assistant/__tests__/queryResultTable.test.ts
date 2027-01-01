import { describe, expect, it } from "vitest";
import type { AssistantCell } from "~/api/assistantChat";
import { parseExactJson } from "~/utils/decimal";
import { filterRows, formatCell, nextSort, profileColumn, sortRows } from "../queryResultTable";

const column = (values: AssistantCell[]) => values.map((value) => [value]);
function sorted(values: AssistantCell[], direction: "asc" | "desc", name = "value") {
  const rows = column(values);
  return sortRows({ columns: [name], rows }, { column: 0, direction }, "en").map(([cell]) => cell);
}
function shown(name: string, values: AssistantCell[], locale = "en") {
  const rows = column(values);
  const profile = profileColumn({ columns: [name], rows }, 0);
  return rows.map((row) => formatCell(row, 0, profile, locale));
}

describe("filtering returned rows", () => {
  const table = parseExactJson<{ columns: string[]; rows: AssistantCell[][] }>(
    '{"columns":["line","output","active"],"rows":[["A-01",9007199254740993,true],["包装线",12345.5,false],["A-02",0,null]]}',
  );
  const profiles = table.columns.map((_, index) => profileColumn(table, index));
  const find = (text: string) => filterRows(table.rows, profiles, text, "en");

  it("matches one cell at a time, ignoring case and outer whitespace", () => {
    expect(find("  a-0 ")).toEqual([table.rows[0], table.rows[2]]);
    expect(find("包装")).toEqual([table.rows[1]]);
    expect(find("FALSE")).toEqual([table.rows[1]]);
    expect(find("02 0")).toEqual([]);
    expect(find("null")).toEqual([]);
    expect(find(".*")).toEqual([]);
    expect(find("   ")).toBe(table.rows);
  });

  it("matches displayed or raw numbers without losing digits or copying rows", () => {
    expect(find("9,007,199,254,740,993")[0]).toBe(table.rows[0]);
    expect(find("9007199254740993")[0]).toBe(table.rows[0]);
    expect(find("9007199254740992")).toEqual([]);
    expect(find("12,345.5")[0]).toBe(table.rows[1]);
    expect(find("12345.5")[0]).toBe(table.rows[1]);
  });
});

describe("result sorting", () => {
  it("cycles ascending, descending and original order, and starts over on another column", () => {
    const first = nextSort(undefined, 1);
    expect(first).toEqual({ column: 1, direction: "asc" });
    expect(nextSort(first, 1)).toEqual({ column: 1, direction: "desc" });
    expect(nextSort({ column: 1, direction: "desc" }, 1)).toBeUndefined();
    expect(nextSort(first, 0)).toEqual({ column: 0, direction: "asc" });
  });

  it("sorts numbers and numeric strings by value", () => {
    expect(sorted(["10.50", "9", -3, "100"], "asc")).toEqual([-3, "9", "10.50", "100"]);
    expect(sorted(["9007199254740993", "9007199254740992"], "asc")).toEqual([
      "9007199254740992",
      "9007199254740993",
    ]);
  });

  it("keeps empty values last in both directions", () => {
    expect(sorted([null, 2, "", 0, 1], "asc")).toEqual([0, 1, 2, null, ""]);
    expect(sorted([null, 2, "", 0, 1], "desc")).toEqual([2, 1, 0, null, ""]);
  });

  it("sorts dates by time across formats, precision and offsets", () => {
    const values = [
      "2026-10-02",
      "2026/9/30",
      "2026-10-01T23:30:00-02:00",
      "2026-10-01 08:00:00.5",
    ];
    expect(sorted(values, "asc")).toEqual([values[1], values[3], values[0], values[2]]);
    expect(sorted(["2026年10月", "2026年9月"], "asc")).toEqual(["2026年9月", "2026年10月"]);
  });

  it("orders numbers before text in a mixed column and codes in natural order", () => {
    expect(sorted(["N/A", 10, 9], "asc")).toEqual([9, 10, "N/A"]);
    expect(sorted(["010", "9", "001"], "asc")).toEqual(["001", "9", "010"]);
    expect(sorted(["L10", "L2"], "asc")).toEqual(["L2", "L10"]);
  });

  it("is stable in both directions and leaves the result untouched", () => {
    const rows: AssistantCell[][] = [
      [1, "a"],
      [0, "b"],
      [1, "c"],
      ["1.0", "d"],
    ];
    const before = structuredClone(rows);
    const result = { columns: ["n", "tag"], rows };
    const tags = (direction: "asc" | "desc") =>
      sortRows(result, { column: 0, direction }, "en").map((row) => row[1]);
    expect(tags("asc")).toEqual(["b", "a", "c", "d"]);
    expect(tags("desc")).toEqual(["a", "c", "d", "b"]);
    expect(rows).toEqual(before);
    expect(sortRows(result, undefined, "en")).toEqual(before);
  });
});

describe("result formatting", () => {
  it("groups quantities without losing digits", () => {
    expect(shown("output", [1234567, -1234.5, 0])).toEqual(["1,234,567", "-1,234.5", "0"]);
    expect(shown("total_amount", ["9007199254740993", "-0.50"])).toEqual([
      "9,007,199,254,740,993",
      "-0.50",
    ]);
    expect(shown("avg", ["1234.12345678901234567890"])).toEqual(["1,234.12345678901234567890"]);
    expect(shown("产量", [12000], "zh")).toEqual(["12,000"]);
    expect(shown("amount", ["1234567.5"], "de")).toEqual(["1.234.567,5"]);
  });

  it("shows exact JSON numbers that a double would round", () => {
    const { rows } = parseExactJson<{ rows: AssistantCell[][] }>('{"rows":[[9007199254740993]]}');
    const amount = profileColumn({ columns: ["amount"], rows }, 0);
    const id = profileColumn({ columns: ["order_id"], rows }, 0);
    expect(formatCell(rows[0], 0, amount, "en")).toBe("9,007,199,254,740,993");
    expect(formatCell(rows[0], 0, id, "en")).toBe("9007199254740993");
  });

  it.each([
    "id",
    "order_id",
    "orderId",
    "ID",
    "line_code",
    "OrderNo",
    "order number",
    "phone",
    "material",
    "工单号",
    "物料编码",
    "设备编号",
    "工单",
    "手机",
  ])("leaves identifiers in %s unchanged and left-aligned", (name) => {
    expect(shown(name, [1234567])).toEqual(["1234567"]);
    expect(profileColumn({ columns: [name], rows: [[1234567]] }, 0).numeric).toBe(false);
  });

  it.each([
    ["year", [2025, 2026]],
    ["统计年份", [2025]],
    ["x", [2025, 2026]],
    ["month", [202501]],
    ["x", [202501, 202512]],
    ["x", [20250131]],
    ["x", ["007", "1234"]],
    ["x", ["12345"]],
    ["x", [13800138000, 13900139000]],
    ["x", [1e21]],
    ["x", ["1234", "N/A"]],
    ["sales_rep", [10023]],
    ["cost_center", [10023]],
  ])("does not group %s %j", (name, values) => {
    expect(shown(name, values)).toEqual(values.map(String));
  });

  it("recognises date columns so that they stay on one line", () => {
    const temporal = (rows: AssistantCell[][]) =>
      profileColumn({ columns: ["x"], rows }, 0).temporal;
    expect(temporal([["2026-01-31"], [null]])).toBe(true);
    expect(temporal([["2026-01-31"], ["later"]])).toBe(false);
    expect(temporal([[null]])).toBe(false);
  });

  it("groups year-like values when the column is clearly a quantity", () => {
    expect(shown("order_count", [2025])).toEqual(["2,025"]);
    expect(shown("total_orders", [2025])).toEqual(["2,025"]);
    expect(shown("订单数", [2025])).toEqual(["2,025"]);
  });
});
