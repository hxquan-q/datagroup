import { describe, expect, it } from "vitest";
import type { Concept } from "~/api/ontology";
import type { TableRelationVO } from "~/api/table-relation";
import { conceptCandidate, primaryKeyCandidate, relationCandidates } from "../ontologyCandidates";

describe("modeling from subject metadata", () => {
  it("retains the table identity and leaves an unknown business definition open", () => {
    expect(
      conceptCandidate({ id: "t", schema: "dw", name: "FactSales", datasource_id: "db" }),
    ).toEqual({ table_id: "t", code: "fact_sales", name: "FactSales", definition: "" });
  });

  it("only proposes a declared single-column key", () => {
    const id = { name: "order_number", primary_key: true };
    expect(primaryKeyCandidate([id])).toBe("order_number");
    expect(primaryKeyCandidate([id, { ...id, name: "line_no" }])).toBeUndefined();
    expect(primaryKeyCandidate([{ name: "id" }])).toBeUndefined();
  });

  it("uses confirmed endpoints and the direction of the registered join", () => {
    const concepts = [
      { id: "line", table_id: "f", name: "Line" },
      { id: "product", table_id: "p", name: "Product" },
    ] as Concept[];
    const join = {
      id: "join",
      fact_table_id: "f",
      dimension_table_id: "p",
      fact_column: "product_id",
      dimension_column: "id",
      cardinality: "MANY_TO_ONE",
    } as TableRelationVO;
    expect(relationCandidates(concepts, [join], [])).toMatchObject([
      { from_concept_id: "line", to_concept_id: "product", cardinality: "MANY_TO_ONE" },
    ]);
    expect(relationCandidates([concepts[0]!], [join], [])).toEqual([]);
    expect(
      relationCandidates([...concepts, { ...concepts[0]!, id: "second" }], [join], []),
    ).toEqual([]);
  });
});
