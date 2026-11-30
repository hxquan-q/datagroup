import type { AssistantResult } from "~/api/assistantChat";

// Bar charts compare a single measure across a short, unambiguous set of categories.
export function selectQueryBar({ columns, rows }: AssistantResult) {
  if (rows.length < 2 || rows.length > 12) return;

  const measures: { measure: string; values: number[] }[] = [];
  const categories: { category: string; labels: string[] }[] = [];
  columns.forEach((column, index) => {
    const name = column.trim();
    if (/(?:^|[_\s])(?:id|code)$|编号|序号|编码/i.test(name) || /(?:Id|ID|Code)$/.test(name))
      return;
    const cells = rows.map((row) => row[index]);
    if (cells.every((value) => typeof value === "number") && cells.every(Number.isFinite)) {
      measures.push({ measure: column, values: cells });
    } else if (cells.every((value) => typeof value === "string")) {
      const labels = cells.map((value) => value.trim());
      if (labels.every(Boolean) && new Set(labels).size === rows.length) {
        categories.push({ category: column, labels });
      }
    }
  });
  const [measure] = measures;
  const [category] = categories;
  if (measure && category && measures.length === 1 && categories.length === 1) {
    return { ...measure, ...category };
  }
}
