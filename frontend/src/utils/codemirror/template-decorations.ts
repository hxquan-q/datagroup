// frontend/src/utils/codemirror/template-decorations.ts
import { ViewPlugin, ViewUpdate, Decoration } from "@codemirror/view";
import type { EditorView, DecorationSet } from "@codemirror/view";
import type { Extension } from "@codemirror/state";

import { templateTags, type TemplateTag } from "./template-tags";

const classes: Record<TemplateTag["kind"], string> = {
  escape: "cm-tpl-escape",
  directive: "cm-tpl-keyword",
  variable: "cm-tpl-var",
  raw: "cm-tpl-raw-var",
};

type Mark = { from: number; to: number; kind: TemplateTag["kind"]; incomplete?: boolean };

/** Color the typed prefix of a tag without underlining the text that follows it. */
function* incompleteTags(text: string, offset: number): Generator<Mark> {
  const openings = [...text.matchAll(/\{\{\{?/g)];
  for (const [index, open] of openings.entries()) {
    const fragment = text.slice(open.index, openings[index + 1]?.index);
    const raw = open[0] === "{{{";
    if (fragment.includes(raw ? "}}}" : "}}")) continue;
    const directive = fragment.match(/^\{\{[ \t]*[#/](?:if|where)(?: +[\p{L}\p{N}_.]+)?/u);
    const prefix = directive ?? fragment.match(/^\{\{\{?[ \t]*[\p{L}\p{N}_.]+(?::[^}\s]*)?/u);
    const from = offset + open.index;
    yield {
      from,
      to: from + (prefix?.[0].length ?? open[0].length),
      kind: directive ? "directive" : raw ? "raw" : "variable",
      incomplete: true,
    };
  }
}

function* templateMarks(text: string): Generator<Mark> {
  let offset = 0;
  for (const tag of templateTags(text)) {
    if (tag.from > offset) yield* incompleteTags(text.slice(offset, tag.from), offset);
    yield tag;
    offset = tag.to;
  }
  if (offset < text.length) yield* incompleteTags(text.slice(offset), offset);
}

export function detectUnclosedRanges(text: string): { from: number; to: number }[] {
  return [...templateMarks(text)]
    .filter((mark) => mark.incomplete)
    .map(({ from, to }) => ({ from, to }));
}

function buildDecorations(view: EditorView): DecorationSet {
  const ranges = [];
  for (const mark of templateMarks(view.state.doc.toString())) {
    const cls = classes[mark.kind] + (mark.incomplete ? " cm-tpl-error" : "");
    ranges.push(Decoration.mark({ class: cls }).range(mark.from, mark.to));
  }
  return Decoration.set(ranges);
}

export const templateDecorations = (): Extension => {
  return ViewPlugin.fromClass(
    class {
      decorations: DecorationSet;
      constructor(view: EditorView) {
        this.decorations = buildDecorations(view);
      }
      update(update: ViewUpdate) {
        if (update.docChanged) {
          this.decorations = buildDecorations(update.view);
        }
      }
    },
    { decorations: (v: { decorations: DecorationSet }) => v.decorations },
  );
};
