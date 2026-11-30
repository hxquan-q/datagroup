import { mermaid } from "@stream-markdown/mermaid";
import {
  completeMarkdownResult,
  type ComarkPlugin,
  type CompletionFunction,
  type StreamMarkdownParserOptions,
} from "vue-stream-markdown";
import type { ChatArtifact } from "./chatArtifact";

const closed = "chat-artifact-closed";
const open = "chat-artifact-open";
type MarkdownSetup = NonNullable<ComarkPlugin["markdownItPlugins"]>[number];
type MarkdownEngine = Parameters<MarkdownSetup>[0];
type InlineRule = Parameters<MarkdownEngine["inline"]["ruler"]["before"]>[2];

export function artifactLanguage(lang?: string | null): ChatArtifact["language"] | undefined {
  const value = lang?.toLowerCase();
  if (value === "html" || value === "svg") return value;
}

export function isClosedArtifact(meta?: string): boolean {
  return meta?.split(/\s+/).at(-1) === closed;
}

export const chatMarkdownOptions: StreamMarkdownParserOptions = {
  plugins: [
    { name: "html" },
    { name: "components" },
    { name: "attributes" },
    {
      name: "chat-numeric-inline-math",
      markdownItPlugins: [
        (markdown: MarkdownEngine) => {
          // Comark's math rule skips every leading digit to avoid confusing
          // currency with math. Accept a closing dollar unless it opens a price.
          const numericMath: InlineRule = (state: Parameters<InlineRule>[0], silent: boolean) => {
            if (state.src[state.pos] !== "$") return false;
            const match = /^\$(\d(?:[^$\\\r\n]|\\.)*)\$(?![\d$])/.exec(
              state.src.slice(state.pos, state.posMax),
            );
            const value = match?.[1];
            if (!value || /\s$/.test(value)) return false;

            if (!silent) {
              const token = state.push("math_inline", "math", 0);
              token.content = value;
              token.markup = "$";
            }
            state.pos += match[0].length;
            return true;
          };
          markdown.inline.ruler.before("escape", "chat_numeric_inline_math", numericMath);
        },
      ],
    },
    {
      name: "chat-artifact-fences",
      markdownItPost({ tokens }) {
        for (const token of tokens) {
          if (token.type !== "fence" || !token.map) continue;
          if (!artifactLanguage(token.info.trim().split(/\s+/, 1)[0])) continue;

          // The parser counts the opening line and body in both cases, but
          // only a real closing fence takes one additional line.
          const bodyLines = token.content
            ? token.content.split("\n").length - Number(token.content.endsWith("\n"))
            : 0;
          const hasClosingFence = token.map[1] - token.map[0] === bodyLines + 2;
          token.info += ` ${hasClosingFence ? closed : open}`;
        }
      },
    },
  ],
};

export const completeChatMarkdown: CompletionFunction = (text) => {
  const result = completeMarkdownResult(text);
  // Let Markdown parse an open fence through EOF; keep the streaming/loading
  // hint but don't mistake a synthetic closing line for a finished artifact.
  if (
    result.completion?.type === "code" &&
    /\n[ \t>]*(?:`{3,}|~{3,})[ \t]*$/.test(result.markdown)
  ) {
    return { ...result, markdown: text };
  }
  return result;
};

export function safeMermaid() {
  const extension = mermaid({
    config: {
      securityLevel: "strict",
      startOnLoad: false,
      htmlLabels: false,
      suppressErrorRendering: true,
    },
  });
  // Diagram config can override settings; image nodes can fetch while Mermaid
  // measures them, before it returns SVG. Render these blocks as source only.
  const supports = (source: string) =>
    !/^\s*---\s*$/m.test(source) &&
    !/%%\{|@\{|<|\b(?:click|classDef|style|linkStyle)\s|^\s*image\b/im.test(source);
  return {
    ...extension,
    supports,
    render: (input: Parameters<typeof extension.render>[0]) =>
      supports(input.code) ? extension.render(input) : Promise.resolve({ valid: false }),
  };
}
