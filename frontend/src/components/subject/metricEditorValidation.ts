import type { FirstPassDedup, MetricParameter, MetricPayload } from "~/api/metric";

export type MetricEditorTab = "identity" | "calculation" | "dimensions" | "execution";

type EditorIssue =
  | { field: "code" | "name"; tab: "identity"; reason: "required" }
  | { field: "measure" | "fact-table"; tab: "calculation"; reason: "definition" }
  | { field: "mapping"; tab: "dimensions"; reason: "mapping" }
  | { field: "first-pass"; tab: "calculation"; reason: "firstPass" }
  | { field: "parameters"; tab: "execution"; reason: "json" | "parameterFields" }
  | { field: "parameters"; tab: "execution"; reason: "duplicate"; name: string }
  | { field: "timeout" | "max-rows"; tab: "execution"; reason: "range"; max: number };

type Checked =
  | { valid: false; issue: EditorIssue }
  | { valid: true; parameters: MetricParameter[]; firstPass?: FirstPassDedup };

export type { EditorIssue };

function nonBlank(value: unknown): value is string {
  return typeof value === "string" && value.trim().length > 0;
}

export function checkMetricEditor(
  form: MetricPayload,
  parametersJson: string,
  firstPassJson: string,
): Checked {
  if (!nonBlank(form.code))
    return { valid: false, issue: { field: "code", tab: "identity", reason: "required" } };
  if (!nonBlank(form.name))
    return { valid: false, issue: { field: "name", tab: "identity", reason: "required" } };

  const hasExpression =
    nonBlank(form.measure_expression) ||
    (nonBlank(form.numerator_expression) && nonBlank(form.denominator_expression));
  if (!nonBlank(form.sql_template)) {
    if (!hasExpression || !nonBlank(form.fact_table_name)) {
      return {
        valid: false,
        issue: {
          field: hasExpression ? "fact-table" : "measure",
          tab: "calculation",
          reason: "definition",
        },
      };
    }
    if (
      (form.dimension_mappings ?? []).some(
        (row) =>
          !nonBlank(row.name) ||
          !nonBlank(row.table_name ?? row.tableName) ||
          !nonBlank(row.column),
      )
    )
      return { valid: false, issue: { field: "mapping", tab: "dimensions", reason: "mapping" } };
  }

  let firstPass: FirstPassDedup | undefined;
  if (firstPassJson.trim()) {
    try {
      const value: unknown = JSON.parse(firstPassJson);
      if (!value || typeof value !== "object" || Array.isArray(value))
        throw new Error("not an object");
      firstPass = value;
    } catch {
      return {
        valid: false,
        issue: { field: "first-pass", tab: "calculation", reason: "firstPass" },
      };
    }
  }

  let parameters: MetricParameter[];
  try {
    const value = JSON.parse(parametersJson.trim() || "[]");
    if (!Array.isArray(value)) throw new Error("not an array");
    const seen = new Set<string>();
    for (const item of value) {
      if (!nonBlank(item?.name) || !nonBlank(item?.type)) {
        return {
          valid: false,
          issue: { field: "parameters", tab: "execution", reason: "parameterFields" },
        };
      }
      const name = item.name.trim();
      if (seen.has(name))
        return {
          valid: false,
          issue: { field: "parameters", tab: "execution", reason: "duplicate", name },
        };
      seen.add(name);
    }
    parameters = value;
  } catch {
    return { valid: false, issue: { field: "parameters", tab: "execution", reason: "json" } };
  }

  const limits = [
    { value: form.timeout, field: "timeout", max: 300 },
    { value: form.max_rows, field: "max-rows", max: 10000 },
  ] as const;
  for (const { value, field, max } of limits) {
    if (value === undefined || !Number.isSafeInteger(value) || value < 1 || value > max) {
      return { valid: false, issue: { field, tab: "execution", reason: "range", max } };
    }
  }
  return { valid: true, firstPass, parameters };
}
