// frontend/src/utils/codemirror/completions/__tests__/template-completions.test.ts
import { describe, it, expect } from "vitest";
import { EditorState } from "@codemirror/state";
import { CompletionContext } from "@codemirror/autocomplete";
import { templateCompletions } from "../template-completions";

/** Create a CompletionContext: cursor is at `|` in the document string. */
function ctx(docWithPipe: string): CompletionContext {
  const pos = docWithPipe.indexOf("|");
  if (pos === -1) throw new Error(`Missing cursor marker '|' in "${docWithPipe}"`);
  const doc = docWithPipe.replace("|", "");
  const state = EditorState.create({ doc });
  return new CompletionContext(state, pos, false);
}

function labels(result: ReturnType<ReturnType<typeof templateCompletions>>): string[] {
  return result?.options?.map((o) => o.label) ?? [];
}

function applyTexts(result: ReturnType<ReturnType<typeof templateCompletions>>): string[] {
  return result?.options?.map((o) => (typeof o.apply === "string" ? o.apply : "")) ?? [];
}

const completions = templateCompletions();

describe("templateCompletions", () => {
  it.each([
    ["{{班|}}", "{{班次}}"],
    ["{{{班|}}}", "{{{班次}}}"],
    ["{{#if 班|}}", "{{#if 班次}}"],
    ["{{班|", "{{班次}}"],
    ["{{班|次}}", "{{班次}}"],
    ["{{班|:早班}}", "{{班次:早班}}"],
    ["{{|:早班}}", "{{班次:早班}}"],
    ["{{ | }}", "{{ 班次 }}"],
    ["{{班|负责人: {{姓名}}", "{{班次}}负责人: {{姓名}}"],
    ["{{班|: {{姓名}}", "{{班次}}: {{姓名}}"],
    ["{{班|负责人: {{姓名:匿名}}", "{{班次}}负责人: {{姓名:匿名}}"],
    ["{{{班|负责人: {{{姓名:匿名}}}", "{{{班次}}}负责人: {{{姓名:匿名}}}"],
    ["{{班|:按{排班表}确定}}", "{{班次:按{排班表}确定}}"],
    ["{{{班|次:晚班}}}", "{{{班次:晚班}}}"],
    ["{{ 班|次 }}", "{{ 班次 }}"],
    ["{{#if 班|次 }}", "{{#if 班次 }}"],
  ])("replaces the complete token at %s", (fragment, expected) => {
    const prefix = "{{班次}} ";
    const context = ctx(prefix + fragment + " AND x = 1");
    const result = completions(context);
    const apply = result?.options.find((option) => option.label === "班次")?.apply;
    if (!result || typeof apply !== "string") throw new Error("missing variable completion");
    const doc = context.state.doc;
    expect(
      doc.sliceString(0, result.from) + apply + doc.sliceString(result.to ?? context.pos),
    ).toBe(prefix + expected + " AND x = 1");
  });

  it("completes an existing where directive without inserting another block", () => {
    const c = ctx("{{#wh|ere}}AND shift_no={{班次}}{{/where}}");
    const r = completions(c);
    const apply = r?.options.find((option) => option.label === "where")?.apply;
    if (!r || typeof apply !== "string") throw new Error("expected an edit to the opening tag");
    expect(
      c.state.doc.sliceString(0, r.from) + apply + c.state.doc.sliceString(r.to ?? c.pos),
    ).toBe("{{#where}}AND shift_no={{班次}}{{/where}}");
  });

  it("keeps escaped literals out of variable suggestions", () => {
    const names = labels(completions(ctx("\\{{班次}} \\{{{产线}}} \\{{#if 车间}} {{|")));
    for (const literal of ["班次", "产线", "车间"]) expect(names).not.toContain(literal);
    expect(completions(ctx("\\{{#if 班次}} {{/|"))).toBeNull();
    expect(completions(ctx("\\{{#|"))).toBeNull();
  });

  it("completes before prose without taking the following text as a default", () => {
    const c = ctx("{{班次}} {{班|负责人: 张三");
    const r = completions(c);
    expect(r?.to).toBe(c.pos);
    expect(applyTexts(r)).toContain("{{班次}}");
  });

  it.each([
    ["{{前缀}} {{前|:{{}}", "前缀", "{{前缀}} {{前缀:{{}}"],
    ["{{班次}} {{{班|负责人: {{{姓名}}}", "班次", "{{班次}} {{{班次}}}负责人: {{{姓名}}}"],
    ["{{姓|负责人: {{姓名}}", "姓名", "{{姓名}}负责人: {{姓名}}"],
  ])("keeps the matching delimiter with its owner in %s", (doc, label, expected) => {
    const c = ctx(doc);
    const r = completions(c);
    const apply = r?.options.find((option) => option.label === label)?.apply;
    if (!r || typeof apply !== "string") throw new Error("missing variable completion");
    expect(
      c.state.doc.sliceString(0, r.from) + apply + c.state.doc.sliceString(r.to ?? c.pos),
    ).toBe(expected);
  });

  it("finds multi-line defaults without offering their literal examples", () => {
    const r = completions(ctx("{{班次:早班\n晚班}} {{{示例:{{#if 产线}}正文}}} {{|"));
    expect(labels(r)).toContain("班次");
    expect(labels(r)).toContain("示例");
    expect(labels(r)).not.toContain("产线");
    expect(completions(ctx("{{班次}} {{{示例:{{班|次}}正文}}}"))).toBeNull();
  });

  it("keeps the condition when completing the name of an existing directive", () => {
    const c = ctx("{{#i|f 班次}}正文{{/if}}");
    const result = completions(c);
    const apply = result?.options.find((option) => option.label === "if")?.apply;
    if (!result || typeof apply !== "string") throw new Error("missing directive");
    expect(
      c.state.doc.sliceString(0, result.from) + apply + c.state.doc.sliceString(result.to ?? c.pos),
    ).toBe("{{#if 班次}}正文{{/if}}");
  });

  it("scans tokens with spaces around variable names", () => {
    const options = labels(completions(ctx("{{ 班次 }} {{#if 产线 }} {{{ 工位 }}} {{ |")));
    expect(options).toEqual(expect.arrayContaining(["班次", "产线", "工位"]));
  });

  it("scans Unicode conditions and defaults and filters suggestions by the typed prefix", () => {
    const source = "{{#if 班次}}{{产线_２.名称:unknown}}{{/if}} {{{𠮷野}}}";
    expect(applyTexts(completions(ctx(source + " {{产|")))).toEqual(["{{产线_２.名称}}"]);
    expect(applyTexts(completions(ctx(source + " {{班|")))).toEqual(["{{班次}}"]);
    expect(applyTexts(completions(ctx(source + " {{{𠮷|")))).toEqual(["{{{𠮷野}}}"]);
  });

  // ---- {{ trigger: variables + directives ----
  describe("{{ trigger", () => {
    it("suggests variables from existing {{var}} in template", () => {
      const result = completions(ctx("{{dept_id}} = {{|}}"));
      expect(labels(result)).toContain("dept_id");
    });

    it("suggests variables from both {{var}} and {{{var}}}", () => {
      const result = completions(ctx("{{name}} {{{table}}} {{|}}"));
      expect(labels(result)).toContain("name");
      expect(labels(result)).toContain("table");
    });

    it("deduplicates same variable name from {{ and {{{", () => {
      const result = completions(ctx("{{x}} {{{x}}} {{|}}"));
      const count = labels(result).filter((l) => l === "x").length;
      expect(count).toBe(1);
    });

    it("suggests #if and #where directives", () => {
      const result = completions(ctx("{{|}}"));
      expect(labels(result)).toContain("#if");
      expect(labels(result)).toContain("#where");
    });

    it("sorts variables by proximity to cursor (nearest first)", () => {
      // {{far}} at pos 0, {{near}} at pos 9, cursor after {{near}} → near first
      const result = completions(ctx("{{far}}   {{near}} {{|}}"));
      const vars = labels(result).filter((l) => !l.startsWith("#"));
      expect(vars[0]).toBe("near");
      expect(vars[1]).toBe("far");
    });

    it("same variable appears nearest, deduplicated", () => {
      // {{x}} at pos 0, {{x}} at pos 7, cursor after second {{x}} → x once
      const result = completions(ctx("{{x}}   {{x}} {{|}}"));
      const vars = labels(result).filter((l) => !l.startsWith("#") && !l.startsWith("_"));
      expect(vars).toEqual(["x"]);
    });

    it("closer variables ranked before farther ones", () => {
      const result = completions(ctx("{{far}}   {{close}} {{|}}"));
      const vars = labels(result).filter((l) => !l.startsWith("#"));
      expect(vars[0]).toBe("close");
      expect(vars[1]).toBe("far");
    });

    it("after-cursor variables still appear at end", () => {
      const result = completions(ctx("{{|}}  {{after}}"));
      const vars = labels(result).filter((l) => !l.startsWith("#"));
      expect(vars).toContain("after");
    });

    it("multiple occurrences use closest distance", () => {
      // {{x}} at 0 (far), {{x}} right before cursor at 16 (near)
      const result = completions(ctx("{{x}}              {{x}} {{|}}"));
      const vars = labels(result).filter((l) => !l.startsWith("#") && !l.startsWith("_"));
      expect(vars).toEqual(["x"]);
    });

    it("filters variables by partial prefix", () => {
      const result = completions(ctx("{{dept}} {{status}} {{d|}}"));
      const vars = labels(result).filter((l) => !l.startsWith("#"));
      expect(vars).toContain("dept");
      expect(vars).not.toContain("status");
    });

    it("#if apply leaves }} open (no closing braces)", () => {
      const result = completions(ctx("{{|}}"));
      const ifApply = applyTexts(result).find((a) => a.startsWith("{{#if"));
      expect(ifApply).toBe("{{#if ");
    });

    it("#where apply is a function (no $1 snippet) in {{ trigger", () => {
      const result = completions(ctx("{{|}}"));
      const whereOption = result?.options?.find((o) => o.label === "#where");
      expect(whereOption).toBeDefined();
      expect(whereOption!.type).toBe("keyword");
      expect(typeof whereOption!.apply).toBe("function");
    });

    it("scans variables defined in {{#if var}}", () => {
      const result = completions(ctx("{{#if status}} ... {{|}}"));
      expect(labels(result)).toContain("status");
    });

    it("scans variable names from {{var:default}}", () => {
      const result = completions(ctx("{{dept_id:default}} {{|}}"));
      expect(labels(result)).toContain("dept_id");
      expect(labels(result)).not.toContain("dept_id:default");
    });
  });

  // ---- {{{ trigger: variables only ----
  describe("{{{ trigger", () => {
    it("suggests variables with triple-brace insertion", () => {
      const result = completions(ctx("{{dept_id}} {{{|}}}"));
      const deptApply = applyTexts(result).find((a) => a.includes("dept_id"));
      expect(deptApply).toBe("{{{dept_id}}}");
    });

    it("does not suggest directives", () => {
      const result = completions(ctx("{{{ |}}}"));
      expect(labels(result)).not.toContain("#if");
      expect(labels(result)).not.toContain("#where");
    });

    it("returns null when no variables exist in template", () => {
      const result = completions(ctx("{{{ |}}}"));
      expect(result).toBeNull();
    });
  });

  // ---- {{# trigger: directive names ----
  describe("{{# trigger", () => {
    it("suggests if and where after {{#", () => {
      const result = completions(ctx("{{#|}}"));
      expect(labels(result)).toEqual(["if", "where"]);
    });

    it("filters by partial prefix: {{#i → only if", () => {
      const result = completions(ctx("{{#i|}}"));
      expect(labels(result)).toEqual(["if"]);
    });

    it("filters by partial prefix: {{#w → only where", () => {
      const result = completions(ctx("{{#w|}}"));
      expect(labels(result)).toEqual(["where"]);
    });

    it("#if apply leaves }} open", () => {
      const result = completions(ctx("{{#i|}}"));
      const ifApply = applyTexts(result).find((a) => a.startsWith("{{#if"));
      expect(ifApply).toBe("{{#if ");
    });

    it("#where apply is a function (no $1 snippet) in {{# trigger", () => {
      const result = completions(ctx("{{#w|}}"));
      const whereOption = result?.options?.find((o) => o.label === "where");
      expect(whereOption).toBeDefined();
      expect(typeof whereOption!.apply).toBe("function");
    });
  });

  // ---- {{/ trigger: only unclosed ----
  describe("{{/ trigger", () => {
    it("suggests unclosed directive", () => {
      const result = completions(ctx("{{#if status}} some text {{/|}}"));
      expect(labels(result)).toContain("if");
    });

    it("suggests multiple unclosed directives", () => {
      const result = completions(ctx("{{#if status}} {{#where}} text {{/|}}"));
      expect(labels(result)).toContain("if");
      expect(labels(result)).toContain("where");
    });

    it("returns null when all directives are closed", () => {
      const result = completions(ctx("{{#if status}} {{/if}} {{/|}}"));
      expect(result).toBeNull();
    });

    it("returns null when no directive is open (blank template)", () => {
      const result = completions(ctx("{{/|}}"));
      expect(result).toBeNull();
    });

    it("filters unclosed by partial prefix", () => {
      const result = completions(ctx("{{#if status}} {{#where}} text {{/i|}}"));
      expect(labels(result)).toContain("if");
      expect(labels(result)).not.toContain("where");
    });

    it("ignores mismatched close: {{#if}}...{{/where}} leaves if open", () => {
      const result = completions(ctx("{{#if a}} {{#where}} {{/where}} {{/|}}"));
      expect(labels(result)).toContain("if");
      expect(labels(result)).not.toContain("where");
    });
  });

  // ---- escaped \{{ ----
  describe("escaped {{", () => {
    it("returns null for \\{{ trigger (double brace)", () => {
      const result = completions(ctx("\\{{|}}"));
      expect(result).toBeNull();
    });

    it("returns null for \\{{{ trigger (triple brace)", () => {
      const result = completions(ctx("\\{{{|}}}"));
      expect(result).toBeNull();
    });
  });

  // ---- system variables ----
  describe("system variables", () => {
    it("suggests system variables when {{_ is typed", () => {
      const result = completions(ctx("{{_|}}"));
      expect(labels(result)).toContain("_user.id");
      expect(labels(result)).toContain("_user.name");
      expect(labels(result)).toContain("_user.display_name");
      expect(labels(result)).toContain("_now");
      expect(labels(result)).toContain("_date");
    });

    it("filters system variables by prefix {{_user.", () => {
      const result = completions(ctx("{{_user.|}}"));
      expect(labels(result)).toContain("_user.id");
      expect(labels(result)).toContain("_user.name");
      expect(labels(result)).toContain("_user.display_name");
      expect(labels(result)).not.toContain("_now");
      expect(labels(result)).not.toContain("_date");
    });

    it("applies system variable with double braces", () => {
      const result = completions(ctx("{{_now|}}"));
      const nowApply = applyTexts(result).find((a) => a.includes("_now"));
      expect(nowApply).toBe("{{_now}}");
    });

    it("suggests system variables in triple braces {{{_|", () => {
      const result = completions(ctx("{{{|}}}"));
      expect(labels(result)).toContain("_user.id");
      expect(labels(result)).toContain("_now");
    });

    it("uses i18n translator for detail when provided", () => {
      const tMock = (key: string) => `translated:${key}`;
      const i18nCompletions = templateCompletions(tMock);
      const result = i18nCompletions(ctx("{{_user.id|}}"));
      const opt = result?.options?.find((o) => o.label === "_user.id");
      expect(opt?.detail).toBe("translated:mcpService.tool.sysVarUserId");
    });
  });

  // ---- unrelated context ----
  describe("no trigger", () => {
    it("returns null for plain text", () => {
      const result = completions(ctx("SELECT * FROM users|"));
      expect(result).toBeNull();
    });

    it("returns null for SQL context", () => {
      const result = completions(ctx("WHERE dept_id = |"));
      expect(result).toBeNull();
    });

    it("returns null after closed {{var}}", () => {
      const result = completions(ctx("{{dept_id}} |"));
      expect(result).toBeNull();
    });
  });
});
