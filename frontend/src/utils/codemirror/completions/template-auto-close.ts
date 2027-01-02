// frontend/src/utils/codemirror/completions/template-auto-close.ts
import { EditorState } from "@codemirror/state";
import type { Extension } from "@codemirror/state";
import { templateTags } from "../template-tags";

/** Keeps an existing outer block's end tag available when adding an inner block. */
export function hasClosingTag(
  text: string,
  from: number,
  to: number,
  block: "if" | "where",
): boolean {
  let depth = 1;
  for (const tag of templateTags(text)) {
    if (tag.from < from && tag.to > from) return true;
    if (tag.kind !== "directive" || tag.block !== block || (tag.from >= from && tag.from < to))
      continue;
    if (!tag.closing) depth++;
    else if (tag.from < from) depth = Math.max(1, depth - 1);
    else if (--depth === 0) return true;
  }
  return false;
}

/**
 * Pure logic: given full document text and cursor position,
 * determines whether `}}` just completed a `{{#if condition` and
 * `{{/if}}` should be auto-inserted.
 *
 * Scans backwards from cursor to find the most recent `{{#if` opening
 * (anywhere on the line, not just at line start).
 *
 * Returns null if no auto-close is needed, otherwise the indent
 * string to use for the inserted block.
 */
export function detectIfClose(fullDocText: string, cursorPos: number): string | null {
  if (cursorPos < 2) return null;
  const last2 = fullDocText.slice(cursorPos - 2, cursorPos);
  if (last2 !== "}}") return null;

  const lineStart = fullDocText.lastIndexOf("\n", cursorPos - 1) + 1;
  const line = fullDocText.slice(lineStart, cursorPos);
  const opening = /(?<!\\)\{\{[ \t]*#if +[\p{L}\p{N}_.]+[ \t]*\}\}$/iu.exec(line);
  if (!opening || hasClosingTag(fullDocText, lineStart + opening.index, cursorPos, "if"))
    return null;
  return line.match(/^\s*/)?.[0] ?? "";
}

/**
 * CodeMirror extension: detects `}}` completing `{{#if condition`
 * and automatically inserts a matching `{{/if}}` on the next line.
 *
 * Uses `EditorState.transactionFilter` — the official CodeMirror 6
 * mechanism for extending transaction specs before they are applied.
 * This avoids the nested-update error that `view.dispatch` in a
 * `ViewPlugin.update` would cause.
 */
export const templateAutoClose = (): Extension => {
  return EditorState.transactionFilter.of((tr) => {
    if (!tr.docChanged) return tr;
    if (!tr.isUserEvent("input.type") && !tr.isUserEvent("input.complete")) return tr;
    // Only react to insertions, never deletions (backspace, delete key)
    if (tr.newDoc.length <= tr.startState.doc.length) return tr;

    const pos = tr.newSelection.main.from;
    const docText = tr.newDoc.toString();
    const indent = detectIfClose(docText, pos);

    if (indent === null) return tr;

    return [
      tr,
      {
        changes: { from: pos, insert: `\n${indent}\n${indent}{{/if}}` },
        selection: { anchor: pos + 1 + indent.length },
        filter: false,
        sequential: true,
      },
    ];
  });
};
