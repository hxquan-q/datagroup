import type { Concept, ConceptRelation } from "~/api/ontology";
import type { TableInfoVO } from "~/api/subject";
import type { TableRelationVO } from "~/api/table-relation";
import { qualifiedTableNameById } from "~/utils/table-name";

export const cardinalitySymbols: Record<string, string> = {
  ONE_TO_ONE: "1:1",
  ONE_TO_MANY: "1:N",
  MANY_TO_ONE: "N:1",
  MANY_TO_MANY: "N:M",
};

export function matchingTableRelations(
  concepts: readonly Concept[],
  tableRelations: readonly TableRelationVO[],
  fromId: string,
  toId: string,
) {
  const from = concepts.find((concept) => concept.id === fromId)?.table_id;
  const to = concepts.find((concept) => concept.id === toId)?.table_id;
  if (!from || !to) return [];
  return tableRelations.filter(
    (relation) =>
      (relation.fact_table_id === from && relation.dimension_table_id === to) ||
      (relation.fact_table_id === to && relation.dimension_table_id === from),
  );
}

export function conceptNeighborhood(id: string, relations: readonly ConceptRelation[]) {
  const edges = relations.filter(
    ({ from_concept_id, to_concept_id }) => from_concept_id === id || to_concept_id === id,
  );
  return {
    edgeIds: new Set(edges.map((edge) => edge.id)),
    nodeIds: new Set([
      id,
      ...edges.flatMap(({ from_concept_id, to_concept_id }) => [from_concept_id, to_concept_id]),
    ]),
  };
}

export function tableRelationLabel(relation: TableRelationVO, tables: readonly TableInfoVO[] = []) {
  const fact = qualifiedTableNameById(relation.fact_table_id, tables, relation.fact_table_name);
  const dimension = qualifiedTableNameById(
    relation.dimension_table_id,
    tables,
    relation.dimension_table_name,
  );
  return `${fact}.${relation.fact_column} → ${dimension}.${relation.dimension_column}`;
}

type Point = { x: number; y: number };
type Box = { width: number; height: number };

/**
 * Attaches an edge to the sides of the two nodes that face each other: top and bottom when the
 * nodes sit in different rows, left and right when they sit side by side or `sidesOnly` is set.
 */
export function conceptEdgeHandles(
  source?: Point,
  target?: Point,
  box: Box = { width: 0, height: 0 },
  sidesOnly = false,
) {
  if (source && target) {
    const gapX = Math.abs(target.x - source.x) - box.width;
    const gapY = Math.abs(target.y - source.y) - box.height;
    if (!sidesOnly && source.y !== target.y && gapY >= gapX) {
      return source.y < target.y
        ? { sourceHandle: "bottom", targetHandle: "top" }
        : { sourceHandle: "top", targetHandle: "bottom" };
    }
    if (source.x > target.x) return { sourceHandle: "left", targetHandle: "right" };
  }
  return { sourceHandle: "right", targetHandle: "left" };
}

export function conceptEdgeLanes(relations: readonly ConceptRelation[]) {
  const groups = new Map<string, ConceptRelation[]>();
  for (const relation of relations) {
    const key = JSON.stringify([relation.from_concept_id, relation.to_concept_id].sort());
    const group = groups.get(key) ?? [];
    group.push(relation);
    groups.set(key, group);
  }
  const lanes = new Map<string, number>();
  for (const group of groups.values()) {
    group.forEach((relation, index) => {
      const direction = relation.from_concept_id <= relation.to_concept_id ? 1 : -1;
      lanes.set(relation.id, (index - (group.length - 1) / 2) * direction);
    });
  }
  return lanes;
}
