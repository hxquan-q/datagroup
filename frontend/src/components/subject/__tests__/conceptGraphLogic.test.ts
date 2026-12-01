import { describe, expect, it } from "vitest";
import type { Concept, ConceptRelation } from "~/api/ontology";
import type { TableRelationVO } from "~/api/table-relation";
import {
  conceptEdgeLanes,
  conceptNeighborhood,
  matchingTableRelations,
} from "../conceptGraphLogic";

describe("ontology graph", () => {
  it("allocates separate lanes to parallel and reverse links", () => {
    const relations = [
      { id: "first", from_concept_id: "a", to_concept_id: "b" },
      { id: "second", from_concept_id: "a", to_concept_id: "b" },
      { id: "reverse", from_concept_id: "b", to_concept_id: "a" },
      { id: "unrelated", from_concept_id: "a", to_concept_id: "c" },
    ] as ConceptRelation[];
    expect(conceptEdgeLanes(relations)).toEqual(
      new Map([
        ["first", -1],
        ["second", 0],
        ["reverse", -1],
        ["unrelated", 0],
      ]),
    );
  });
  const concepts = [
    { id: "work", table_id: "orders" },
    { id: "pass", table_id: "passes" },
    { id: "station", table_id: "stations" },
  ] as Concept[];

  it("accepts physical joins in both directions and excludes joins to neighboring tables", () => {
    const joins = [
      { id: "forward", fact_table_id: "orders", dimension_table_id: "passes" },
      { id: "reverse", fact_table_id: "passes", dimension_table_id: "orders" },
      { id: "other", fact_table_id: "passes", dimension_table_id: "stations" },
    ] as TableRelationVO[];
    expect(matchingTableRelations(concepts, joins, "work", "pass").map(({ id }) => id)).toEqual([
      "forward",
      "reverse",
    ]);
    expect(matchingTableRelations(concepts, joins, "work", "missing")).toEqual([]);
  });

  it("includes both incoming and outgoing one-hop edges without following a second hop", () => {
    const edges = [
      { id: "incoming", from_concept_id: "work", to_concept_id: "pass" },
      { id: "outgoing", from_concept_id: "pass", to_concept_id: "station" },
      { id: "second", from_concept_id: "station", to_concept_id: "line" },
    ] as ConceptRelation[];
    expect(conceptNeighborhood("pass", edges)).toEqual({
      edgeIds: new Set(["incoming", "outgoing"]),
      nodeIds: new Set(["pass", "work", "station"]),
    });
  });
});
