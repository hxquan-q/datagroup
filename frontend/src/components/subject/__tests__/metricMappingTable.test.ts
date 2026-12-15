import { describe, expect, it } from "vitest";
import { mappingTableKey, resolveMappingTable } from "../metricMappingTable";

const ods = { id: "ods-orders", schema: "ods", name: "orders" };
const dw = { id: "dw-orders", schema: "dw", name: "orders" };
const plants = { id: "plants", schema: "reference", name: "plants" };

describe("resolveMappingTable", () => {
  it("returns the table of a selected option, whatever schema the row had", () => {
    expect(resolveMappingTable([ods, dw], mappingTableKey("dw", "orders"), "ods", "")).toBe(dw);
  });

  it("keeps a typed name inside the schema the row already has", () => {
    expect(resolveMappingTable([plants], "plants", "staging", "")).toBeUndefined();
    expect(resolveMappingTable([ods, dw], "orders", " dw ", "ods")).toBe(dw);
  });

  it("takes the only table of a typed name when the row has no schema", () => {
    expect(resolveMappingTable([plants], " plants ", "", "manufacturing")).toBe(plants);
  });

  it("resolves same-name tables through the fact schema when the row has no schema", () => {
    expect(resolveMappingTable([ods, dw], "orders", "", "dw")).toBe(dw);
    expect(resolveMappingTable([ods, dw], "orders", "", "")).toBeUndefined();
  });
});
