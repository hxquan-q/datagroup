// frontend/src/utils/codemirror/completions/template-completions.ts
import { type CompletionContext, type CompletionResult } from "@codemirror/autocomplete";
import type { EditorView } from "@codemirror/view";
import { templateTags, type TemplateTag } from "../template-tags";
import { hasClosingTag } from "./template-auto-close";

const DIRECTIVES = ["if", "where"] as const;

export interface SystemVariable {
  name: string;
  detail: string;
  i18nKey: string;
}

// Keep in sync with backend SystemVariableResolver.SYSTEM_VARIABLES
export const SYSTEM_VARIABLES: readonly SystemVariable[] = [
  { name: "_user.id", detail: "Current user ID", i18nKey: "mcpService.tool.sysVarUserId" },
  { name: "_user.name", detail: "Current username", i18nKey: "mcpService.tool.sysVarUserName" },
  {
    name: "_user.display_name",
    detail: "Current user display name",
    i18nKey: "mcpService.tool.sysVarUserDisplayName",
  },
  {
    name: "_now",
    detail: "Current timestamp (yyyy-MM-dd HH:mm:ss)",
    i18nKey: "mcpService.tool.sysVarNow",
  },
  { name: "_date", detail: "Current date (yyyy-MM-dd)", i18nKey: "mcpService.tool.sysVarDate" },
] as const;

/**
 * Extract variable names from `{{var}}`, `{{{var}}}`, `{{#if var}}`,
 * and default-value forms like `{{var:default}}` in the template.
 * Returns deduplicated sorted array.
 */
function scanVariables(tags: TemplateTag[], cursorPos: number): string[] {
  const names = new Map<string, { dist: number; before: boolean }>();

  for (const tag of tags) {
    if (tag.kind === "escape" || !tag.name) continue;
    const dist = Math.abs(tag.from - cursorPos);
    const before = tag.from <= cursorPos;
    const existing = names.get(tag.name);
    if (
      !existing ||
      dist < existing.dist ||
      (dist === existing.dist && before && !existing.before)
    ) {
      names.set(tag.name, { dist, before });
    }
  }

  return [...names.entries()]
    .sort((a, b) => {
      // 1. Distance (ascending)
      if (a[1].dist !== b[1].dist) return a[1].dist - b[1].dist;
      // 2. Before cursor first
      if (a[1].before !== b[1].before) return a[1].before ? -1 : 1;
      // 3. Alphabetical fallback
      return a[0].localeCompare(b[0]);
    })
    .map(([name]) => name);
}

/**
 * Analyse unclosed pair count: {{#if|where}} vs {{/if|where}} before cursor.
 * Returns list of directive names that are still open.
 */
function analyseUnclosed(textBeforeCursor: string): string[] {
  const stack: string[] = [];
  for (const tag of templateTags(textBeforeCursor)) {
    if (tag.kind !== "directive") continue;
    if (!tag.closing) stack.push(tag.block);
    else if (stack.at(-1) === tag.block) stack.pop();
  }
  return [...new Set(stack)];
}

function insertWhere(view: EditorView, _completion: unknown, from: number, to: number) {
  const head = "{{#where}}\n  ";
  view.dispatch({
    changes: { from, to, insert: head + "\n{{/where}}" },
    selection: { anchor: from + head.length },
  });
}

/** Preserve an existing default or condition. An unfinished tag ends at the cursor. */
function completionTail(
  text: string,
  pos: number,
  current: TemplateTag | undefined,
  closing: string,
) {
  const end = text.indexOf(closing, pos);
  if (end >= 0) {
    const rest = text.slice(pos, end);
    if (current) {
      const tail = rest.match(/^[\p{L}\p{N}_.]*/u)?.[0] ?? "";
      return { suffix: rest.slice(tail.length) + closing, to: current.to };
    }
    if (!rest.trim() || rest.startsWith(":")) {
      return { suffix: rest + closing, to: end + closing.length };
    }
  }
  const partial = text.slice(pos, pos + closing.length).match(/^\}+/u);
  return { suffix: closing, to: pos + (partial?.[0].length ?? 0) };
}

export function templateCompletions(
  t?: (key: string) => string,
): (ctx: CompletionContext) => CompletionResult | null {
  return (ctx: CompletionContext): CompletionResult | null => {
    const { pos, state } = ctx;
    const match = ctx.matchBefore(
      /(?<![\\{])\{\{(?:\{|[ \t]*#if +|[ \t]*[#\/])?[ \t]*[\p{L}\p{N}_.]*$/u,
    );
    if (!match) return null;
    const partial = match.text.match(/[\p{L}\p{N}_.]*$/u)?.[0] ?? "";
    const open = match.text.slice(0, match.text.length - partial.length);
    const triple = open.startsWith("{{{");
    if (triple && !ctx.explicit && !partial && open.length > 3) return null;
    const closing = triple ? "}}}" : "}}";

    // Complete the whole token when editing a name inside a closed placeholder.
    const text = state.doc.toString();
    const tags = [...templateTags(text, match.from)];
    if (tags.some((tag) => tag.from < match.from && tag.to > match.from)) return null;
    const current = tags.find((tag) => tag.from === match.from);
    const next = tags.find((tag) => tag.from > match.from);
    const { suffix, to } = completionTail(text.slice(0, next?.from), pos, current, closing);
    const where = () => (hasClosingTag(text, match.from, to, "where") ? "{{#where}}" : insertWhere);
    const options: Array<CompletionResult["options"][number]> = [];

    if (open.trimEnd().endsWith("#")) {
      for (const name of DIRECTIVES) {
        if (name.startsWith(partial))
          options.push({
            label: name,
            type: "keyword",
            apply:
              name === "where"
                ? where()
                : current?.kind === "directive" && current.block === "if"
                  ? "{{#if" + suffix
                  : "{{#if ",
          });
      }
    } else if (open.trimEnd().endsWith("/")) {
      for (const name of analyseUnclosed(state.doc.sliceString(0, match.from))) {
        if (name.startsWith(partial))
          options.push({ label: name, type: "keyword", apply: "{{/" + name + "}}" });
      }
    } else {
      const variables = scanVariables(tags, pos);
      const builtins = new Set(SYSTEM_VARIABLES.map((variable) => variable.name));
      for (const name of variables) {
        if (!builtins.has(name) && name.startsWith(partial))
          options.push({ label: name, type: "variable", apply: open + name + suffix });
      }
      for (const sys of SYSTEM_VARIABLES) {
        if (sys.name.startsWith(partial)) {
          options.push({
            label: sys.name,
            type: "variable",
            detail: t ? t(sys.i18nKey) : sys.detail,
            apply: open + sys.name + suffix,
          });
        }
      }
      if (!triple && !open.includes("#") && !suffix.startsWith(":")) {
        if ("if".startsWith(partial))
          options.push({ label: "#if", type: "keyword", apply: "{{#if " });
        if ("where".startsWith(partial))
          options.push({ label: "#where", type: "keyword", apply: where() });
      }
    }
    return options.length ? { from: match.from, to, options, filter: false } : null;
  };
}
