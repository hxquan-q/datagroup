import { describe, expect, it } from "vitest";
import type { MetricPayload } from "~/api/metric";
import { checkMetricEditor } from "../metricEditorValidation";

const definition: MetricPayload = {
  code: "first_pass",
  name: "First pass",
  measure_expression: "COUNT(*)",
  fact_table_name: "production",
  timeout: 30,
  max_rows: 100,
};

describe("metric editor validation", () => {
  it("routes missing inputs and incomplete definitions to their owning tabs", () => {
    expect(checkMetricEditor({ ...definition, code: " " }, "[]", "")).toMatchObject({
      valid: false,
      issue: { tab: "identity", field: "code" },
    });
    expect(checkMetricEditor({ ...definition, fact_table_name: "" }, "[]", "")).toMatchObject({
      valid: false,
      issue: { tab: "calculation", field: "fact-table" },
    });
    expect(
      checkMetricEditor(
        { ...definition, dimension_mappings: [{ name: "shift", column: "id" }] },
        "[]",
        "",
      ),
    ).toMatchObject({
      valid: false,
      issue: { tab: "dimensions", field: "mapping" },
    });
  });

  it("accepts SQL-only metrics and the two supported mappings of the table name", () => {
    expect(
      checkMetricEditor({ ...definition, fact_table_name: "", sql_template: "SELECT 1" }, "[]", ""),
    ).toMatchObject({ valid: true });
    expect(
      checkMetricEditor(
        {
          ...definition,
          dimension_mappings: [
            { name: "shift", tableName: "shift_dim", column: "code" },
            { name: "line", table_name: "line_dim", column: "line_code" },
          ],
        },
        "[]",
        "",
      ),
    ).toMatchObject({ valid: true });
  });

  it("distinguishes malformed parameters, duplicates and numeric bounds", () => {
    expect(checkMetricEditor(definition, "{}", "")).toMatchObject({
      issue: { field: "parameters", reason: "json" },
    });
    expect(checkMetricEditor(definition, '[{"name":8,"type":"string"}]', "")).toMatchObject({
      issue: { reason: "parameterFields" },
    });
    expect(
      checkMetricEditor(
        definition,
        '[{"name":"shift","type":"string"},{"name":" shift ","type":"string"}]',
        "",
      ),
    ).toMatchObject({
      issue: { field: "parameters", reason: "duplicate", name: "shift" },
    });
    expect(checkMetricEditor({ ...definition, max_rows: 2.4 }, "[]", "")).toMatchObject({
      issue: { field: "max-rows", reason: "range", max: 10000 },
    });
  });

  it("does not flatten non-default first-pass or named parameter properties", () => {
    const firstPass = {
      partition_columns: ["barcode"],
      order_columns: ["time_at"],
      eligibility: [{ column: "accepted", value: 1, include_null: true }],
    };
    const parameters = [{ name: "line", type: "string", default_value: "B", required: true }];
    expect(
      checkMetricEditor(definition, JSON.stringify(parameters), JSON.stringify(firstPass)),
    ).toEqual({
      valid: true,
      firstPass,
      parameters,
    });
    expect(checkMetricEditor(definition, "[]", "false")).toMatchObject({
      issue: { field: "first-pass", reason: "firstPass" },
    });
  });
});
