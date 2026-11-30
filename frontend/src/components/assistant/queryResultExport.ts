import type { AssistantCell, AssistantResult } from "~/api/assistantChat";

const FORMULA_PREFIX = /^[\t\r ]*[=+\-@]/;

export function queryResultToCsv({ columns, rows }: AssistantResult) {
  const lines = [
    columns.map((column) => csvCell(column)),
    ...rows.map((row) => columns.map((_, index) => csvValue(row[index]))),
  ];
  return `\uFEFF${lines.map((line) => line.join(",")).join("\r\n")}`;
}

export function downloadQueryResultCsv(result: AssistantResult) {
  const blob = new Blob([queryResultToCsv(result)], { type: "text/csv;charset=utf-8" });
  const url = URL.createObjectURL(blob);
  const link = document.createElement("a");
  link.href = url;
  link.download = `governed-query-${new Date().toISOString().replaceAll(/[:.]/g, "-")}.csv`;
  link.click();
  window.setTimeout(() => URL.revokeObjectURL(url), 1000);
}

function csvValue(value: AssistantCell | undefined) {
  if (typeof value === "number" || typeof value === "boolean") return String(value);
  return csvCell(cellText(value));
}

function csvCell(value: string) {
  const safe = FORMULA_PREFIX.test(value) ? `'${value}` : value;
  return /[",\r\n]/.test(safe) ? `"${safe.replaceAll('"', '""')}"` : safe;
}

function cellText(value: AssistantCell | undefined) {
  if (value === null || value === undefined) return "";
  return String(value);
}
