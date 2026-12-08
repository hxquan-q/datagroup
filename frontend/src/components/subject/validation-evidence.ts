import type { MetricVO } from "~/api/metric";
import type { TableInfoVO } from "~/api/tableinfo";

export function safeEvidence(evidence?: Record<string, unknown> | null) {
  if (!evidence || evidence.result_redacted === true) return null;
  const copy = { ...evidence };
  if (copy.sample_rows_redacted === true) delete copy.sample_rows;
  return copy;
}

export function resultPreview(evidence: Record<string, unknown>) {
  const fields = Array.isArray(evidence.columns)
    ? evidence.columns.map((field) => (typeof field === "string" ? field : ""))
    : [];
  const rows =
    evidence.sample_rows_redacted !== true && Array.isArray(evidence.sample_rows)
      ? evidence.sample_rows.slice(0, 5).filter(Array.isArray)
      : [];
  return {
    fields,
    rows,
    rowCount:
      typeof evidence.returned_rows === "number" && Number.isSafeInteger(evidence.returned_rows)
        ? evidence.returned_rows
        : undefined,
    truncated: evidence.truncated === true,
    redacted: evidence.sample_rows_redacted === true,
  };
}

type FieldUse = "time" | "partition" | "sort" | "eligibility" | "dimension";
interface DefinedField {
  name: string;
  use: FieldUse;
  dimension?: string;
}
interface DefinedTable {
  schema?: string;
  name: string;
  fact: boolean;
  fields: DefinedField[];
}

export function metricSourceTables(metric: MetricVO): DefinedTable[] {
  // Same precedence as QueryMetricExecutor: a complete structured definition wins even
  // when a fallback template is stored. Never infer field mappings from the fallback SQL.
  const measure =
    metric.measure_expression?.trim() ||
    (metric.numerator_expression?.trim() && metric.denominator_expression?.trim());
  if (!metric.fact_table_name?.trim() || !measure) return [];
  const grouped = new Map<string, DefinedTable>();
  function table(name?: string, schema?: string, fact = false) {
    if (!name?.trim()) return;
    const key = JSON.stringify([schema || "", name]);
    const existing = grouped.get(key);
    if (existing) return existing;
    const entry: DefinedTable = { name, schema, fact, fields: [] };
    grouped.set(key, entry);
    return entry;
  }
  function field(
    entry: DefinedTable | undefined,
    use: FieldUse,
    name?: string,
    dimension?: string,
  ) {
    if (
      entry &&
      name?.trim() &&
      !entry.fields.some(
        (item) => item.name === name && item.use === use && item.dimension === dimension,
      )
    )
      entry.fields.push({ name, use, dimension });
  }
  const fact = table(metric.fact_table_name, metric.fact_schema, true);
  field(fact, "time", metric.time_field);
  for (const value of metric.first_pass_dedup?.partition_columns ?? [])
    field(fact, "partition", value);
  for (const value of metric.first_pass_dedup?.order_columns ?? []) field(fact, "sort", value);
  for (const value of metric.first_pass_dedup?.eligibility ?? [])
    field(fact, "eligibility", value.column);
  for (const mapping of metric.dimension_mappings ?? []) {
    if (!mapping) continue;
    const group = table(
      mapping.table_name ?? mapping.tableName,
      mapping.schema || metric.fact_schema,
    );
    field(group, "dimension", mapping.column, mapping.name);
  }
  return [...grouped.values()];
}

export function findSourceTable(
  definition: Pick<DefinedTable, "schema" | "name">,
  datasourceId: string,
  tables: readonly TableInfoVO[],
) {
  const matches = tables.filter(
    (table) =>
      table.datasource_id === datasourceId &&
      table.name.toLowerCase() === definition.name.toLowerCase() &&
      (!definition.schema || table.schema?.toLowerCase() === definition.schema.toLowerCase()),
  );
  return matches.length === 1 ? matches[0] : undefined;
}
