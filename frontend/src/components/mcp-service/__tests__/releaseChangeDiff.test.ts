import { describe, expect, it } from "vitest";
import { changeDetailFields, changeFieldLabelKey, formatChangeValue } from "../releaseChangeDiff";

describe("release change comparison", () => {
  it("lists only changed fields for a modification, in before then after order", () => {
    expect(
      changeDetailFields(
        { code: "yield", measure_expression: "SUM(a)", description: "Old" },
        { code: "yield", measure_expression: "SUM(b)", description: "Old", owner: "Alice" },
      ),
    ).toEqual([
      { key: "measure_expression", before: "SUM(a)", after: "SUM(b)" },
      { key: "owner", before: undefined, after: "Alice" },
    ]);
  });

  it("compares nested objects independent of key order", () => {
    expect(
      changeDetailFields(
        { config: { enabled: true, nested: { a: 1, b: 2 } }, name: "Old" },
        { config: { nested: { b: 2, a: 1 }, enabled: true }, name: "New" },
      ),
    ).toEqual([{ key: "name", before: "Old", after: "New" }]);
  });

  it("lists every field when an object is added or deleted", () => {
    expect(changeDetailFields(null, { enabled: false, tool_type: "EXECUTE_SQL" })).toEqual([
      { key: "enabled", after: false },
      { key: "tool_type", after: "EXECUTE_SQL" },
    ]);
    expect(changeDetailFields({ table_name: "orders", schema: "public" }, null)).toEqual([
      { key: "table_name", before: "orders" },
      { key: "schema", before: "public" },
    ]);
    expect(changeDetailFields(null, null)).toEqual([]);
  });

  it("shows every field when a modification has identical sides", () => {
    expect(changeDetailFields({ code: "x" }, { code: "x" })).toEqual([
      { key: "code", before: "x", after: "x" },
    ]);
  });

  it("formats scalars, lists and nested values for the comparison panel", () => {
    expect(formatChangeValue("")).toBe("—");
    expect(formatChangeValue(null)).toBe("—");
    expect(formatChangeValue([])).toBe("—");
    expect(formatChangeValue(["a", "b"])).toBe("a, b");
    expect(formatChangeValue(3)).toBe("3");
    expect(formatChangeValue({ nested: [1, 2] })).toBe('{\n  "nested": [\n    1,\n    2\n  ]\n}');
  });

  it("labels known change fields and leaves unknown fields untranslated", () => {
    expect(changeFieldLabelKey("measure_expression")).toBe(
      "mcpService.release.fields.measure_expression",
    );
    expect(changeFieldLabelKey("permission_dimension")).toBe(
      "mcpService.release.fields.permission_dimension",
    );
    expect(changeFieldLabelKey("unknown_field")).toBeUndefined();
  });
});
