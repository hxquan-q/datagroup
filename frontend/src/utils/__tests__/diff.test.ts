import { describe, expect, it } from "vitest";
import { collapseDiff, diffLines, hasChanges } from "../diff";

describe("diffLines", () => {
  it("marks identical values as all context", () => {
    const lines = diffLines("a\nb\nc", "a\nb\nc");
    expect(lines.every((line) => line.kind === "context")).toBe(true);
    expect(hasChanges(lines)).toBe(false);
  });

  it("detects a changed middle line", () => {
    const lines = diffLines("one\ntwo\nthree", "one\nTWO\nthree");
    expect(lines.map((line) => line.kind)).toEqual(["context", "remove", "add", "context"]);
    expect(hasChanges(lines)).toBe(true);
  });

  it("handles empty before value as pure addition", () => {
    const lines = diffLines("", "new");
    expect(lines).toEqual([{ kind: "add", text: "new" }]);
  });

  it("handles empty after value as pure removal", () => {
    const lines = diffLines("old", "");
    expect(lines).toEqual([{ kind: "remove", text: "old" }]);
  });

  it("returns no lines when both values are empty", () => {
    expect(diffLines("", "")).toEqual([]);
    expect(hasChanges(diffLines("", ""))).toBe(false);
  });

  it("handles single-line replacement", () => {
    const lines = diffLines("old value", "new value");
    expect(lines).toContainEqual({ kind: "remove", text: "old value" });
    expect(lines).toContainEqual({ kind: "add", text: "new value" });
  });

  it("normalizes CRLF line endings", () => {
    const lines = diffLines("a\r\nb", "a\nb");
    expect(lines.every((line) => line.kind === "context")).toBe(true);
  });

  it("collapses long unchanged runs around a change", () => {
    const before = ["h", ...Array.from({ length: 20 }, (_, i) => `c${i}`), "old", "t"].join("\n");
    const after = ["h", ...Array.from({ length: 20 }, (_, i) => `c${i}`), "new", "t"].join("\n");
    const collapsed = collapseDiff(diffLines(before, after), 1);
    const gaps = collapsed.filter((line) => line.kind === "gap");
    expect(gaps.length).toBeGreaterThan(0);
    expect(collapsed.some((line) => line.kind === "remove" && line.text === "old")).toBe(true);
    expect(collapsed.some((line) => line.kind === "add" && line.text === "new")).toBe(true);
    // Context lines far from the change are elided.
    expect(collapsed.filter((line) => line.kind === "context").length).toBeLessThan(20);
  });
});
