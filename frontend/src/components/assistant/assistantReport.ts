export type AssistantReportSegment =
  | { type: "markdown"; text: string }
  | { type: "result"; index: number };

const RESULT_MARKER = /^<!--\s*query_result\s*:\s*(\d+)\s*-->$/;
const FENCE = /^\s*(`{3,}|~{3,})/;

export function splitAssistantReport(reply: string, resultCount: number) {
  const segments: AssistantReportSegment[] = [];
  const used = new Set<number>();
  const markdown: string[] = [];
  let fence: string | undefined;

  function flushMarkdown() {
    const text = markdown.join("\n").trim();
    markdown.length = 0;
    if (text) segments.push({ type: "markdown", text });
  }

  for (const line of reply.split("\n")) {
    const fenceMatch = line.match(FENCE);
    if (fence) {
      markdown.push(line);
      if (fenceMatch?.[1]?.startsWith(fence[0]) && fenceMatch[1].length >= fence.length) {
        fence = undefined;
      }
      continue;
    }
    if (fenceMatch) {
      fence = fenceMatch[1];
      markdown.push(line);
      continue;
    }

    const marker = line.trim().match(RESULT_MARKER);
    if (!marker) {
      markdown.push(line);
      continue;
    }

    const index = Number(marker[1]) - 1;
    if (index >= 0 && index < resultCount && !used.has(index)) {
      flushMarkdown();
      used.add(index);
      segments.push({ type: "result", index });
    }
  }
  flushMarkdown();

  for (let index = 0; index < resultCount; index += 1) {
    if (!used.has(index)) segments.push({ type: "result", index });
  }
  return segments;
}
