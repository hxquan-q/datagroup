import { describe, expect, it } from "vitest";
import { tableColumnKey } from "../responsiveTable";

describe("responsive table column labels", () => {
  it.each(["ep", "el"])("joins headers and body cells by the %s column identifier", (namespace) => {
    const id = `${namespace}-table_12_column_25`;
    expect(tableColumnKey(["is-right", id, "console-action-column"])).toBe(id);
    expect(tableColumnKey([id, "is-hidden"])).toBe(id);
  });

  it("ignores gutters and cells without an Element Plus column", () => {
    expect(tableColumnKey(["ep-table__cell", "gutter"])).toBeUndefined();
    expect(tableColumnKey(["detail_column_25"])).toBeUndefined();
  });
});
