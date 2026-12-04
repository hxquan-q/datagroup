import { describe, expect, it } from "vitest";
import type { Concept, ConceptRelation } from "~/api/ontology";
import type { TableRelationVO } from "~/api/table-relation";
import {
  conceptEdgeHandles,
  conceptEdgeLanes,
  conceptNeighborhood,
  matchingTableRelations,
} from "../conceptGraphLogic";

describe("ontology graph", () => {
  it("attaches links in both directions to the facing sides of the nodes", () => {
    const left = { x: 0, y: 0 };
    const right = { x: 320, y: 12 };
    const below = { x: 0, y: 120 };
    expect(conceptEdgeHandles(left, right)).toEqual({
      sourceHandle: "right",
      targetHandle: "left",
    });
    expect(conceptEdgeHandles(right, left)).toEqual({
      sourceHandle: "left",
      targetHandle: "right",
    });
    expect(conceptEdgeHandles(left, below)).toEqual({
      sourceHandle: "bottom",
      targetHandle: "top",
    });
    expect(conceptEdgeHandles(below, left)).toEqual({
      sourceHandle: "top",
      targetHandle: "bottom",
    });
  });

  it("uses top and bottom between rows, and the sides in focus columns", () => {
    const box = { width: 240, height: 64 };
    const parent = { x: 791, y: 324 };
    const child = { x: 651, y: 488 };
    const farChild = { x: 931, y: 652 };
    expect(conceptEdgeHandles(parent, child, box)).toEqual({
      sourceHandle: "bottom",
      targetHandle: "top",
    });
    expect(conceptEdgeHandles(child, parent, box)).toEqual({
      sourceHandle: "top",
      targetHandle: "bottom",
    });
    expect(conceptEdgeHandles(child, farChild, box)).toEqual({
      sourceHandle: "bottom",
      targetHandle: "top",
    });
    expect(conceptEdgeHandles(parent, child, box, true)).toEqual({
      sourceHandle: "left",
      targetHandle: "right",
    });
  });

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
