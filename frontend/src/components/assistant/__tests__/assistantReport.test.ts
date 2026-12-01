import { describe, expect, it } from "vitest";
import { assistantReportPlainText, splitAssistantReport } from "../assistantReport";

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

  it("does not close a fence on an inner fence line with a language tag", () => {
    const segments = splitAssistantReport(
      "示例：\n```markdown\n```markdown\n<!-- query_result:1 -->\n```\n```\n结束",
      1,
    );

    expect(segments[0]).toEqual({
      type: "markdown",
      text: "示例：\n```markdown\n```markdown\n<!-- query_result:1 -->\n```\n```\n结束",
    });
    expect(segments[1]).toEqual({ type: "result", index: 0 });
  });

  it("keeps reference link definitions available in earlier fragments", () => {
    const segments = splitAssistantReport(
      "见[证据][evidence]。\n<!-- query_result:1 -->\n更多说明。\n\n[evidence]: https://example.com",
      1,
    );

    expect(segments[0]).toEqual({
      type: "markdown",
      text: "见[证据][evidence]。\n\n[evidence]: https://example.com",
    });
    expect(segments[1]).toEqual({ type: "result", index: 0 });
  });

  it("recognizes fences with CRLF line endings", () => {
    const segments = splitAssistantReport(
      "示例：\r\n```markdown\r\n<!-- query_result:1 -->\r\n```\r\n结束\r\n<!-- query_result:1 -->",
      1,
    );

    expect(segments.at(-1)).toEqual({ type: "result", index: 0 });
    expect(segments[0]).toEqual({
      type: "markdown",
      text: "示例：\r\n```markdown\r\n<!-- query_result:1 -->\r\n```\r\n结束",
    });
  });

  it("copying without markers preserves fenced blank lines exactly", () => {
    const reply = "前文\n```text\nfirst\n\n\nsecond\n```\n后文";

    expect(assistantReportPlainText(reply)).toBe(reply);
  });

  it("copying with markers still preserves fenced blank lines", () => {
    const reply = "前文\n<!-- query_result:1 -->\n```text\nfirst\n\n\nsecond\n```";

    expect(assistantReportPlainText(reply)).toBe("前文\n\n```text\nfirst\n\n\nsecond\n```");
  });

  it("removes evidence markers from plain copied text", () => {
    expect(assistantReportPlainText("结论。\n<!-- query_result:1 -->\n建议。")).toBe(
      "结论。\n\n建议。",
    );
  });
});
