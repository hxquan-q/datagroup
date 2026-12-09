import type { MetricVO } from "~/api/metric";

export type MetricDimensionRow = { name: string; field: string; description: string };

export function metricDefinitionKind(metric: MetricVO) {
  if (metric.numerator_expression && metric.denominator_expression) return "ratio";
  return metric.measure_expression ? "measure" : "sql";
}

export function metricDimensionRows(
  metric: Pick<MetricVO, "allowed_dimensions" | "dimension_mappings" | "fact_schema">,
): MetricDimensionRow[] {
  const mappings = metric.dimension_mappings ?? [];
  return [...new Set(metric.allowed_dimensions ?? [])].map((name) => {
    const matched = mappings.filter((mapping) => mapping.name === name);
    const mapping = matched.length === 1 ? matched[0] : undefined;
    const table = mapping?.table_name?.trim() || mapping?.tableName?.trim();
    // Structured metric joins default an omitted dimension schema to the metric's fact schema.
    const schema = mapping?.schema?.trim() || metric.fact_schema;
    return {
      name,
      field:
        table && mapping?.column?.trim()
          ? [schema, table, mapping.column].filter(Boolean).join(".")
          : "",
      description: mapping?.description ?? "",
    };
  });
}

export function readMetricListQuery(query: Record<string, unknown>) {
  const integer = (value: unknown, fallback: number) =>
    typeof value === "string" &&
    /^\d+$/.test(value) &&
    Number.isSafeInteger(Number(value)) &&
    Number(value) > 0
      ? Number(value)
      : fallback;
  return {
    q: typeof query.metric_q === "string" ? query.metric_q.trim() : "",
    page: integer(query.metric_page, 1),
    size: [10, 20, 50, 100].includes(Number(query.metric_size))
      ? integer(query.metric_size, 20)
      : 20,
  };
}
