export type AssistantReportSegment =
  { type: "markdown"; text: string } | { type: "result"; index: number };

const RESULT_MARKER = /^<!--\s*query_result\s*:\s*(\d+)\s*-->$/;
const FENCE = /^\s*(`{3,}|~{3,})([^\r\n]*)\r?$/;
const LINK_DEFINITION = /^\s{0,3}\[[^\]]+\]:\s*\S+[^\r\n]*\r?$/;

type FenceToken = { marker: string; info: string };

function fenceToken(line: string): FenceToken | undefined {
  const match = line.match(FENCE);
  if (!match?.[1]) return undefined;
  return { marker: match[1], info: match[2] ?? "" };
}

function closesFence(token: FenceToken | undefined, fence: FenceToken) {
  return Boolean(
    token?.marker.startsWith(fence.marker[0]) &&
    token.marker.length >= fence.marker.length &&
    !token.info.trim(),
  );
}

function linkDefinitions(reply: string) {
  const definitions: string[] = [];
  let fence: FenceToken | undefined;
  for (const line of reply.split("\n")) {
    const token = fenceToken(line);
    if (fence) {
      if (closesFence(token, fence)) fence = undefined;
      continue;
    }
    if (token) {
      fence = token;
      continue;
    }
    if (LINK_DEFINITION.test(line)) definitions.push(line.trim());
  }
  return definitions;
}

export function splitAssistantReport(reply: string, resultCount: number) {
  const segments: AssistantReportSegment[] = [];
  const definitions = linkDefinitions(reply);
  const used = new Set<number>();
  const markdown: string[] = [];
  let fence: FenceToken | undefined;

  function flushMarkdown() {
    let text = markdown.join("\n").trim();
    markdown.length = 0;
    if (!text) return;
    const missing = definitions.filter((definition) => !text.includes(definition));
    if (missing.length) text += `\n\n${missing.join("\n")}`;
    segments.push({ type: "markdown", text });
  }

  for (const line of reply.split("\n")) {
    const token = fenceToken(line);
    if (fence) {
      markdown.push(line);
      if (closesFence(token, fence)) fence = undefined;
      continue;
    }
    if (token) {
      fence = token;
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

export function assistantReportPlainText(reply: string) {
  const lines: string[] = [];
  let fence: FenceToken | undefined;
  let removed = false;
  for (const line of reply.split("\n")) {
    const token = fenceToken(line);
    if (fence) {
      lines.push(line);
      if (closesFence(token, fence)) fence = undefined;
      continue;
    }
    if (token) {
      fence = token;
      lines.push(line);
      continue;
    }
    if (RESULT_MARKER.test(line.trim())) {
      removed = true;
      if (lines.at(-1) !== "") lines.push("");
      continue;
    }
    lines.push(line);
  }
  return removed ? lines.join("\n").trim() : reply;
}
