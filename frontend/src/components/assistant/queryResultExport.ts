import type { AssistantCell, AssistantResult } from "~/api/assistantChat";
import { downloadBlob, downloadUrl } from "~/utils/download";
import { cellText, type ResultTable } from "./queryResultTable";

const FORMULA_PREFIX = /^[\t\r ]*[=+\-@]/;
const NEGATIVE_NUMBER = /^-\d+(?:\.\d+)?$/;

export function queryResultToCsv({ columns, rows }: ResultTable) {
  const lines = [
    columns.map((column) => csvCell(guardFormula(column))),
    ...rows.map((row) => columns.map((_, index) => csvCell(safeValue(row, index)))),
  ];
  return `\uFEFF${lines.map((line) => line.join(",")).join("\r\n")}`;
}

/** Tab-separated text that spreadsheets paste into cells; quoting keeps tabs and line breaks inside a cell. */
export function queryResultToTsv({ columns, rows }: ResultTable) {
  const lines = [
    columns.map((column) => tsvCell(guardFormula(column))),
    ...rows.map((row) => columns.map((_, index) => tsvCell(safeValue(row, index)))),
  ];
  return lines.map((line) => line.join("\t")).join("\n");
}

export function downloadQueryResultCsv(result: AssistantResult) {
  const blob = new Blob([queryResultToCsv(result)], { type: "text/csv;charset=utf-8" });
  downloadBlob(blob, `${exportName(result)}-${timestamp()}.csv`);
}

export function downloadQueryResultChart(result: AssistantResult, dataUrl: string) {
  downloadUrl(dataUrl, `${exportName(result)}-chart-${timestamp()}.png`, false);
}

function exportName({ kind }: AssistantResult) {
  return kind === "sql" ? "ad-hoc-query" : "metric-query";
}

function timestamp() {
  return new Date().toISOString().replaceAll(/[:.]/g, "-");
}

function safeValue(row: AssistantCell[], index: number) {
  const text = cellText(row, index);
  return typeof row[index] === "string" ? guardFormula(text) : text;
}

/** Stops a spreadsheet from running text as a formula; a plain negative number is not a formula. */
function guardFormula(value: string) {
  return FORMULA_PREFIX.test(value) && !NEGATIVE_NUMBER.test(value) ? `'${value}` : value;
}

function csvCell(value: string) {
  return /[",\r\n;]/.test(value) ? quote(value) : value;
}

function tsvCell(value: string) {
  return /["\t\r\n]/.test(value) ? quote(value) : value;
}

function quote(value: string) {
  return `"${value.replaceAll('"', '""')}"`;
}
