import type { Concept, ConceptRelation } from "~/api/ontology";
import type { TableRelationVO } from "~/api/table-relation";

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

export function tableRelationLabel(relation: TableRelationVO) {
  return `${relation.fact_table_name || relation.fact_table_id}.${relation.fact_column} → ${relation.dimension_table_name || relation.dimension_table_id}.${relation.dimension_column}`;
}
