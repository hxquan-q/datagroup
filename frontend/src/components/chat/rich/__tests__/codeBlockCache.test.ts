import { describe, expect, it } from "vitest";
import { highlightCode, type TokenizedCode } from "~/components/ai-elements/code-block/utils";

function highlightedSource(code: string): Promise<string> {
  return new Promise<TokenizedCode>((resolve) => {
    const cached = highlightCode(code, "html", resolve);
    if (cached) resolve(cached);
  }).then(({ tokens }) =>
    tokens
      .flat()
      .map(({ content }) => content)
      .join("\n"),
  );
}

describe("code block highlight cache", () => {
  it("keeps equal-length sources with the same prefix and suffix separate", async () => {
    const padding = " ".repeat(120);
    const first = `<main>${padding}<p>alpha</p>${padding}</main>`;
    const second = `<main>${padding}<p>bravo</p>${padding}</main>`;

    expect(await highlightedSource(first)).toContain("alpha");
    expect(await highlightedSource(second)).toContain("bravo");
  });
});
