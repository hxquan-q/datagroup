import { describe, expect, it } from "vitest";
import type { TableRelationVO } from "~/api/table-relation";
import {
  changeRelationTable,
  relationDraft,
  relationFieldAllowed,
  relationPayload,
} from "../relation-editor-state";

const saved: TableRelationVO = {
  id: "relation",
  name: "Order customer",
  subject_id: "subject",
  fact_table_id: "orders",
  fact_column: "customer_id",
  dimension_table_id: "customers",
  dimension_column: "id",
  cardinality: "MANY_TO_ONE",
  owner: "Modeling",
  description: "Existing relationship",
};

describe("relationship editor state", () => {
  it("only clears the field on the endpoint whose table changed", () => {
    const draft = relationDraft(saved);
    expect(changeRelationTable(draft, "fact", "orders")).toBe(draft);
    expect(changeRelationTable(draft, "fact", "payments")).toMatchObject({
      fact_table_id: "payments",
      fact_column: undefined,
      dimension_table_id: "customers",
      dimension_column: "id",
    });
  });
  it("uses the current table's fields and preserves an unchanged saved field", () => {
    expect(relationFieldAllowed("old_id", undefined, [{ name: "new_id" }])).toBe(false);
    expect(relationFieldAllowed("new_id", undefined, [{ name: "new_id" }])).toBe(true);
    expect(relationFieldAllowed("old_id", "old_id", undefined)).toBe(true);
    expect(relationFieldAllowed(undefined, undefined, undefined)).toBe(false);
  });
  it("keeps existing table identities out of an update, preserving notes and selected columns", () => {
    const draft = relationDraft(saved);
    expect(relationPayload(draft, saved)).toEqual({
      fact_column: "customer_id",
      dimension_column: "id",
      cardinality: "MANY_TO_ONE",
      owner: "Modeling",
      description: "Existing relationship",
    });
    expect(relationPayload(draft, null)).toEqual(draft);
  });
});
