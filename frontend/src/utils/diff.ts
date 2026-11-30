export type DiffKind = "context" | "remove" | "add" | "gap";

export interface DiffLine {
  kind: DiffKind;
  text: string;
}

const MAX_CELLS = 250_000;

function splitLines(value: string) {
  if (!value) return [""];
  const lines = value.replace(/\r\n/g, "\n").split("\n");
  return lines;
}

/**
 * Line-level diff between two values, produced as a single ordered list of
 * context/remove/add rows suitable for a before/after review rendering.
 * Falls back to a whole-block replacement when the inputs are too large for
 * an exact LCS comparison.
 */
export function diffLines(before: string, after: string): DiffLine[] {
  const a = splitLines(before);
  const b = splitLines(after);
  const n = a.length;
  const m = b.length;

  if (n * m > MAX_CELLS) {
    return [
      ...a.map((text) => ({ kind: "remove" as const, text })),
      ...b.map((text) => ({ kind: "add" as const, text })),
    ];
  }

  // LCS lengths table, (n+1) x (m+1), row-major.
  const dp = new Uint32Array((n + 1) * (m + 1));
  const at = (i: number, j: number) => i * (m + 1) + j;
  for (let i = n - 1; i >= 0; i--) {
    for (let j = m - 1; j >= 0; j--) {
      dp[at(i, j)] =
        a[i] === b[j] ? dp[at(i + 1, j + 1)] + 1 : Math.max(dp[at(i + 1, j)], dp[at(i, j + 1)]);
    }
  }

  const out: DiffLine[] = [];
  let i = 0;
  let j = 0;
  while (i < n && j < m) {
    if (a[i] === b[j]) {
      out.push({ kind: "context", text: a[i] });
      i++;
      j++;
    } else if (dp[at(i + 1, j)] >= dp[at(i, j + 1)]) {
      out.push({ kind: "remove", text: a[i] });
      i++;
    } else {
      out.push({ kind: "add", text: b[j] });
      j++;
    }
  }
  while (i < n) out.push({ kind: "remove", text: a[i++] });
  while (j < m) out.push({ kind: "add", text: b[j++] });
  return out;
}

export function hasChanges(lines: DiffLine[]) {
  return lines.some((line) => line.kind === "remove" || line.kind === "add");
}

/**
 * Collapses long runs of unchanged context lines to a few lines around each
 * change, inserting `gap` markers, so large values stay reviewable.
 */
export function collapseDiff(lines: DiffLine[], radius = 2): DiffLine[] {
  const result: DiffLine[] = [];
  let i = 0;
  while (i < lines.length) {
    if (lines[i].kind !== "context") {
      result.push(lines[i]);
      i++;
      continue;
    }
    let j = i;
    while (j < lines.length && lines[j].kind === "context") j++;
    const run = lines.slice(i, j);
    if (run.length <= 2 * radius + 1) {
      result.push(...run);
    } else {
      result.push(...run.slice(0, radius), { kind: "gap", text: "" }, ...run.slice(-radius));
    }
    i = j;
  }
  return result;
}
