import { describe, expect, it } from "vitest";
import type { MetricVO } from "~/api/metric";
import type { TableInfoVO } from "~/api/tableinfo";
import {
  findSourceTable,
  metricSourceTables,
  resultPreview,
  safeEvidence,
} from "../validation-evidence";

const metric: MetricVO = {
  id: "m",
  name: "Count",
  code: "count",
  subject_id: "subject",
  data_source_id: "source",
  fact_schema: "prod",
  fact_table_name: "checks",
  time_field: "event_date",
  measure_expression: "COUNT(*)",
  first_pass_dedup: { partition_columns: ["serial", "serial"], order_columns: ["checked_at"] },
  dimension_mappings: [
    { table_name: "checks", name: "line", column: "line_code" },
    { schema: "ref", tableName: "plant", name: "plant", column: "plant_id" },
  ],
};

describe("validation evidence and metric definitions", () => {
  it("groups explicit references and does not infer physical fields from custom SQL or output aliases", () => {
    expect(metricSourceTables(metric)).toEqual([
      {
        schema: "prod",
        name: "checks",
        fact: true,
        fields: [
          { name: "event_date", use: "time" },
          { name: "serial", use: "partition" },
          { name: "checked_at", use: "sort" },
          { name: "line_code", use: "dimension", dimension: "line" },
        ],
      },
      {
        schema: "ref",
        name: "plant",
        fact: false,
        fields: [{ name: "plant_id", use: "dimension", dimension: "plant" }],
      },
    ]);
    expect(metricSourceTables({ ...metric, sql_template: "SELECT 1" })).toEqual(
      metricSourceTables(metric),
    );
    expect(
      metricSourceTables({ ...metric, measure_expression: "", sql_template: "SELECT 1" }),
    ).toEqual([]);
    expect(
      resultPreview({ columns: ["label"], sample_rows: [[5], [null]], returned_rows: 2 }),
    ).toMatchObject({ fields: ["label"], rows: [[5], [null]], rowCount: 2 });
  });

  it("uses only a unique same-datasource table and ignores ambiguous unqualified names", () => {
    const main: TableInfoVO = { id: "A", name: "Checks", schema: "prod", datasource_id: "source" };
    const tables = [
      main,
      { ...main, id: "B", schema: "backup" },
      { ...main, id: "C", datasource_id: "other" },
    ];
    expect(findSourceTable({ name: "CHECKS", schema: "prod" }, "source", tables)).toBe(main);
    expect(findSourceTable({ name: "CHECKS" }, "source", tables)).toBeUndefined();
    expect(findSourceTable({ name: "count", schema: "prod" }, "source", tables)).toBeUndefined();
  });

  it("omits redacted values from raw and structured evidence without losing result columns", () => {
    const evidence = { columns: ["label"], sample_rows: [["masked"]], sample_rows_redacted: true };
    expect(safeEvidence(evidence)).not.toHaveProperty("sample_rows");
    expect(resultPreview(evidence)).toMatchObject({ fields: ["label"], rows: [], redacted: true });
    expect(safeEvidence({ ...evidence, result_redacted: true })).toBeNull();
  });
});
