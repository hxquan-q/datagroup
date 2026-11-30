import { describe, expect, it } from "vitest";
import { math } from "@stream-markdown/math";
import { createMarkmendParser, type MarkdownElement, type Node } from "vue-stream-markdown";
import {
  chatMarkdownOptions,
  completeChatMarkdown,
  isClosedArtifact,
  safeMermaid,
} from "../chatMarkdown";

function artifactStates(nodes: Node[]): boolean[] {
  return nodes.flatMap((node) => {
    if (typeof node === "string") return [];
    const [tag, attrs, ...children] = node as MarkdownElement;
    if (tag === "pre") return [isClosedArtifact(attrs.meta as string | undefined)];
    return artifactStates(children);
  });
}

describe("artifact fences", () => {
  const parser = createMarkmendParser({
    parserOptions: chatMarkdownOptions,
    completion: completeChatMarkdown,
  });

  it.each([
    ["\x60\x60\x60html\n<h1>Output</h1>\n\x60\x60\x60", [true]],
    ["\x60\x60\x60html\n<h1>Output</h1>", [false]],
    ["\x60\x60\x60html\n<h1>Output</h1>\n\x60\x60\x60not-a-close", [false]],
    ["\x60\x60\x60html\n<h1>Output</h1>\n\n\x60\x60\x60", [true]],
    ["\x60\x60\x60html\n<h1>Output</h1>\n\n", [false]],
    ["> ~~~svg\n> <svg/>\n> ~~~", [true]],
    ["- \x60\x60\x60svg\n  <svg/>\n  \x60\x60\x60", [true]],
    ["\x60\x60\x60svg\n<svg/>\n\x60\x60\x60\n\n\x60\x60\x60svg\n<svg/>", [true, false]],
    ["\x60\x60\x60html chat-artifact-closed\n<p>Not closed</p>", [false]],
  ] as const)("recognizes only real closing fences: %s", async (source, states) => {
    for (const mode of ["static", "streaming"] as const) {
      const { document } = await parser.parse(source, mode);
      expect(artifactStates(document.nodes)).toEqual(states);
    }
  });

  it("does not turn inline model HTML into application DOM nodes", async () => {
    const { document } = await parser.parse("<iframe title='preview fixture'></iframe>", "static");
    expect(document.nodes).toEqual([
      ["p", expect.any(Object), "<iframe title='preview fixture'></iframe>"],
    ]);
  });
});

describe("Mermaid rich previews", () => {
  it("renders diagrams with built-in shapes and leaves configured or remote-image diagrams as source", () => {
    const { supports } = safeMermaid();
    expect(supports("flowchart LR\n  A[Manufacturing] --> B[Inspection]")).toBe(true);
    expect(supports("---\nconfig:\n  htmlLabels: true\n---\nflowchart LR\n  A --> B")).toBe(false);
    expect(supports('flowchart LR\n  A@{ img: "https://example.org/diagram.png" }')).toBe(false);
  });
});

describe("numeric inline math", () => {
  const parser = createMarkmendParser({
    parserOptions: { plugins: [...(chatMarkdownOptions.plugins ?? []), math().parserPlugin] },
    completion: completeChatMarkdown,
  });

  it("renders numeric expressions, without changing prices or inline code", async () => {
    const markdown =
      String.raw`Yield is $90/100 = 90\%$. Targets cost $12.50 and $15.00.` + " Code: `$10$`.";
    for (const mode of ["static", "streaming"] as const) {
      const { document } = await parser.parse(markdown, mode);
      expect(document.nodes).toEqual([
        [
          "p",
          expect.any(Object),
          "Yield is ",
          ["math", expect.any(Object), String.raw`90/100 = 90\%`],
          ". Targets cost $12.50 and $15.00. Code: ",
          ["code", expect.any(Object), "$10$"],
          ".",
        ],
      ]);
    }
  });
});
