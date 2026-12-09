import { describe, it, expect } from "vitest";
import { metricDimensionRows, readMetricListQuery } from "../metricCatalogState";

describe("metric catalog state", () => {
  it("reads normalized deep-link filters without accepting arbitrary page sizes", () => {
    expect(
      readMetricListQuery({ metric_q: " Station ", metric_page: "3", metric_size: "10" }),
    ).toEqual({
      q: "Station",
      page: 3,
      size: 10,
    });
    expect(
      readMetricListQuery({ metric_q: ["other", "value"], metric_page: "2e4", metric_size: "101" }),
    ).toEqual({
      q: "",
      page: 1,
      size: 20,
    });
  });

  it("describes only allowed dimensions using the structured metric schema default", () => {
    expect(
      metricDimensionRows({
        fact_schema: "mfg",
        allowed_dimensions: ["station", "plant", "station", "shift"],
        dimension_mappings: [
          { name: "station", table_name: "units", column: "station_id", description: "Work cell" },
          { name: "plant", table_name: "plant_dim", column: "plant_code" },
          { name: "unlisted", column: "secret_value" },
        ],
      }),
    ).toEqual([
      { name: "station", field: "mfg.units.station_id", description: "Work cell" },
      { name: "plant", field: "mfg.plant_dim.plant_code", description: "" },
      { name: "shift", field: "", description: "" },
    ]);
  });

  it("does not select an arbitrary resolution for a duplicate or incomplete mapping", () => {
    expect(
      metricDimensionRows({
        allowed_dimensions: ["station", "shift"],
        dimension_mappings: [
          { name: "station", table_name: "a", column: "id" },
          { name: "station", table_name: "b", column: "id" },
          { name: "shift", table_name: "b", column: "" },
        ],
      }).map((item) => item.field),
    ).toEqual(["", ""]);
  });
});
