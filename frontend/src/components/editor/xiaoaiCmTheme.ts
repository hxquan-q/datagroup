import { HighlightStyle, syntaxHighlighting } from "@codemirror/language";
import { EditorView } from "@codemirror/view";
import { tags } from "@lezer/highlight";

const highlight = HighlightStyle.define([
  { tag: tags.keyword, color: "var(--code-keyword)", fontWeight: "600" },
  { tag: tags.string, color: "var(--status-success)" },
  { tag: tags.number, color: "var(--status-warning)" },
  { tag: tags.comment, color: "var(--ink-secondary)", fontStyle: "italic" },
  { tag: tags.typeName, color: "var(--brand-primary)" },
  { tag: tags.operator, color: "var(--code-operator)" },
  { tag: tags.variableName, color: "var(--code-variable)" },
]);

export const xiaoaiEditorTheme = [
  EditorView.theme({
    "&": {
      backgroundColor: "var(--surface-default)",
      color: "var(--ink-primary)",
      fontFamily: "var(--font-mono)",
      fontSize: "var(--font-size-body)",
      border: "1px solid var(--stroke-default)",
      borderRadius: "var(--radius-control)",
      minHeight: "120px",
    },
    "&.cm-focused": { outline: "none", borderColor: "var(--brand-primary)" },
    "&.cm-focused .cm-placeholder": { opacity: "0" },
    ".cm-scroller": { fontFamily: "var(--font-mono)", minHeight: "inherit" },
    ".cm-gutters": {
      backgroundColor: "var(--surface-canvas)",
      color: "var(--ink-secondary)",
      fontSize: "var(--font-size-support)",
      borderRight: "1px solid var(--stroke-default)",
    },
    ".cm-activeLine": { backgroundColor: "var(--surface-canvas)" },
    ".cm-activeLineGutter": {
      backgroundColor: "var(--surface-subtle)",
      color: "var(--ink-secondary)",
    },
    ".cm-cursor, .cm-dropCursor": { borderLeftColor: "var(--ink-primary)" },
    "& .cm-selectionBackground, &.cm-focused > .cm-scroller > .cm-selectionLayer .cm-selectionBackground, & .cm-content ::selection":
      {
        backgroundColor: "var(--brand-light-7)",
      },
    ".cm-tooltip": {
      backgroundColor: "var(--surface-default)",
      color: "var(--ink-primary)",
      borderColor: "var(--stroke-strong)",
    },
    ".cm-tooltip-autocomplete > ul > li[aria-selected]": {
      backgroundColor: "var(--brand-soft)",
      color: "var(--ink-primary)",
    },
  }),
  syntaxHighlighting(highlight),
];
