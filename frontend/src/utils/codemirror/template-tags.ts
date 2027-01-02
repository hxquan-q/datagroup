export type TemplateTag = { from: number; to: number } & (
  | { kind: "escape" }
  | { kind: "variable" | "raw"; name: string }
  | { kind: "directive"; block: "if" | "where"; closing: boolean; name?: string }
);

function variableName(content: string) {
  const name = content.split(":", 1)[0];
  return /^[\p{L}\p{N}_.]+$/u.test(name) ? name : undefined;
}

/** Complete tags use the same delimiters as HandlebarsStyleParser. A default belongs to its variable. */
export function* templateTags(text: string, editingFrom?: number): Generator<TemplateTag> {
  const opener = /\\?\{\{\{?/g;
  let match;
  while ((match = opener.exec(text))) {
    const from = match.index;
    if (match[0].startsWith("\\")) {
      yield { from, to: opener.lastIndex, kind: "escape" };
      continue;
    }

    const raw = match[0] === "{{{";
    const close = raw ? "}}}" : "}}";
    const end = text.indexOf(close, opener.lastIndex);
    if (end === -1) continue;
    const content = text.slice(opener.lastIndex, end).trim();
    const to = end + close.length;
    const directive = !raw && /^([#/])\s*(if|where)(?: +([\p{L}\p{N}_.]+))?$/iu.exec(content);
    if (directive) {
      const block = directive[2].toLowerCase() === "if" ? "if" : "where";
      const closing = directive[1] === "/";
      const name = directive[3];
      if (Boolean(name) !== (!closing && block === "if")) continue;
      yield { from, to, kind: "directive", block, closing, name };
    } else {
      const name = variableName(content);
      if (!name) continue;
      // A name being typed before another variable can appear to share its closing braces.
      if (from === editingFrom) {
        const next = content.lastIndexOf(match[0]);
        if (
          next >= 0 &&
          content[next - 1] !== "\\" &&
          variableName(content.slice(next + match[0].length).trim())
        )
          continue;
      }
      yield { from, to, kind: raw ? "raw" : "variable", name };
    }
    opener.lastIndex = to;
  }
}
