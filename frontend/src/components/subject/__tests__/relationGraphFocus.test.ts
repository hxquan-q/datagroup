import { describe, expect, it } from "vitest";
import { oneHopFocus } from "../relationGraphFocus";

const edges = [
  { key: "ab", factTableId: "a", dimensionTableId: "b" },
  { key: "bc", factTableId: "b", dimensionTableId: "c" },
  { key: "b2c", factTableId: "b", dimensionTableId: "c" },
  { key: "ca", factTableId: "c", dimensionTableId: "a" },
  { key: "cd", factTableId: "c", dimensionTableId: "d" },
];

describe("oneHopFocus", () => {
  it("keeps incoming and outgoing links but excludes links between neighbors and second hops", () => {
    expect(oneHopFocus("b", edges)).toEqual({
      tables: new Set(["a", "b", "c"]),
      links: new Set(["ab", "bc", "b2c"]),
    });
  });

  it("isolates unlinked tables and clears focus when no table is active", () => {
    expect(oneHopFocus("x", edges)).toEqual({ tables: new Set(["x"]), links: new Set() });
    expect(oneHopFocus("", edges)).toBeNull();
  });
});
