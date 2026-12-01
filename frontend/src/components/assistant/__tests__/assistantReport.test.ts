import { describe, expect, it } from "vitest";
import { splitAssistantReport } from "../assistantReport";

describe("assistant report segments", () => {
  it("interleaves referenced results into the markdown answer", () => {
    const segments = splitAssistantReport(
      "结论：L1 更好。\n<!-- query_result:1 -->\n原因在于首检通过率。",
      1,
    );

    expect(segments).toEqual([
      { type: "markdown", text: "结论：L1 更好。" },
      { type: "result", index: 0 },
      { type: "markdown", text: "原因在于首检通过率。" },
    ]);
  });

  it("appends unreferenced results after the answer", () => {
    const segments = splitAssistantReport("只有文字结论。", 2);

    expect(segments).toEqual([
      { type: "markdown", text: "只有文字结论。" },
      { type: "result", index: 0 },
      { type: "result", index: 1 },
    ]);
  });

  it("ignores duplicate and out-of-range markers", () => {
    const segments = splitAssistantReport(
      "甲\n<!-- query_result:1 -->\n乙\n<!-- query_result:1 -->\n丙\n<!-- query_result:9 -->",
      1,
    );

    expect(segments).toEqual([
      { type: "markdown", text: "甲" },
      { type: "result", index: 0 },
      { type: "markdown", text: "乙\n丙" },
    ]);
  });

  it("does not treat marker examples inside fenced code as references", () => {
    const segments = splitAssistantReport(
      "示例：\n```markdown\n<!-- query_result:1 -->\n```\n结束",
      1,
    );

    expect(segments).toEqual([
      {
        type: "markdown",
        text: "示例：\n```markdown\n<!-- query_result:1 -->\n```\n结束",
      },
      { type: "result", index: 0 },
    ]);
  });
});
