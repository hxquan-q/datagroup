// frontend/src/utils/codemirror/completions/__tests__/template-auto-close.test.ts
import { describe, it, expect } from "vitest";
import { detectIfClose } from "../template-auto-close";

describe("detectIfClose", () => {
  it("reserves the closing tag of the outer condition when inserting an inner one", () => {
    const start = "{{#if 产线}}\n  {{#if 班次}}";
    expect(detectIfClose(start + "\n{{/if}}", start.length)).toBe("  ");
    expect(detectIfClose(start + "\n  {{ /if }}\n{{/if}}", start.length)).toBeNull();
  });

  it("treats block examples inside raw defaults as text", () => {
    const start = "{{{示例:{{#if 产线}}文本}}}{{#if 班次}}";
    expect(detectIfClose(start + "查看{{班次}}{{/if}}", start.length)).toBeNull();
  });

  it("keeps a matching end tag after a body with nested and escaped conditions", () => {
    const start = "{{#if 班次}}";
    const body = "AND shift_no = {{班次}}\n{{#if 产线}} AND line = {{产线}}{{/if}}";
    expect(detectIfClose(start + body + "{{/if}}", start.length)).toBeNull();
    expect(detectIfClose(start + body, start.length)).toBe("");
    expect(detectIfClose(start + "\\{{#if 产线}}{{/if}}", start.length)).toBeNull();
    expect(detectIfClose(start + "\\{{/if}}", start.length)).toBe("");
    const spaced = "  {{#if 班次 }}";
    expect(detectIfClose(spaced, spaced.length)).toBe("  ");
  });

  it.each(["班次", "产线_２.名称", "𠮷野"])("closes a condition named %s", (name) => {
    const doc = "  {{#if " + name + "}}";
    expect(detectIfClose(doc, doc.length)).toBe("  ");
  });

  it.each(["\\{{#if 班次}}", "{{#if }}", "{{#if 班-次}}"])(
    "ignores a literal or invalid %s",
    (doc) => {
      expect(detectIfClose(doc, doc.length)).toBeNull();
    },
  );

  it("returns indent when }} completes {{#if condition", () => {
    const doc = "{{#if status}}";
    expect(detectIfClose(doc, doc.length)).toBe("");
  });

  it("returns indent with leading whitespace preserved", () => {
    const doc = "  {{#if status}}";
    expect(detectIfClose(doc, doc.length)).toBe("  ");
  });

  it("returns null when cursor is not preceded by }}", () => {
    const doc = "{{#if status";
    expect(detectIfClose(doc, doc.length)).toBeNull();
  });

  it("returns null for regular {{var}} (not an if directive)", () => {
    const doc = "{{dept_id}}";
    expect(detectIfClose(doc, doc.length)).toBeNull();
  });

  it("returns null when {{/if}} already exists right after", () => {
    expect(detectIfClose("{{#if status}}{{/if}}", 16)).toBeNull();
  });

  it("treats IF as case-insensitive", () => {
    const doc = "{{#IF status}}";
    expect(detectIfClose(doc, doc.length)).toBe("");
  });

  it("treats /IF in guard as case-insensitive", () => {
    expect(detectIfClose("{{#if status}}{{/IF}}", 16)).toBeNull();
  });

  it("returns null for {{#where}} (only if triggers auto-close)", () => {
    const doc = "{{#where}}";
    expect(detectIfClose(doc, doc.length)).toBeNull();
  });

  it("returns indent for multiline document", () => {
    const doc = `SELECT *\n  {{#if status}}`;
    expect(detectIfClose(doc, doc.length)).toBe("  ");
  });

  it("returns null with cursor at position 0", () => {
    expect(detectIfClose("", 0)).toBeNull();
  });

  it("returns null with cursor at position 1", () => {
    expect(detectIfClose("x", 1)).toBeNull();
  });

  it("returns null when {{/if}} with spaces appears right after", () => {
    expect(detectIfClose("{{#if status}}{{ /if }}", 16)).toBeNull();
  });

  it("allows dot in variable name: {{#if table.col}}", () => {
    const doc = "{{#if table.col}}";
    expect(detectIfClose(doc, doc.length)).toBe("");
  });

  // ---- mid-line {{#if (not at line start) ----
  it("detects {{#if}} mid-line after SQL", () => {
    const doc = "SELECT * FROM users {{#if status}}";
    expect(detectIfClose(doc, doc.length)).toBe("");
  });

  it("detects {{#if}} mid-line with WHERE clause", () => {
    const doc = "WHERE dept_id = {{dept}} {{#if status}}";
    expect(detectIfClose(doc, doc.length)).toBe("");
  });

  it("returns null for mid-line {{#where}} (not if)", () => {
    const doc = "SELECT * FROM users {{#where}}";
    expect(detectIfClose(doc, doc.length)).toBeNull();
  });

  it("detects mid-line {{#if}} preserving indent from SQL", () => {
    const doc = `SELECT *\n  FROM users\n  {{#if status}}`;
    expect(detectIfClose(doc, doc.length)).toBe("  ");
  });
});
