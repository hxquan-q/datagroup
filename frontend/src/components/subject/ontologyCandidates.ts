import type { TableColumnVO } from "~/api/column";
import {
  cardinalities,
  type Concept,
  type ConceptRelation,
  type ConceptRelationInput,
} from "~/api/ontology";
import type { TableInfoVO } from "~/api/subject";
import type { TableRelationVO } from "~/api/table-relation";
import { tableRelationLabel } from "./conceptGraphLogic";

export function conceptCandidate(table: TableInfoVO) {
  const code = table.name
    .replace(/([a-z0-9])([A-Z])/g, "$1_$2")
    .toLowerCase()
    .replace(/[^a-z0-9_]+/g, "_");
  return {
    code: /^[a-z]/.test(code) ? code.slice(0, 128) : "",
    name: (table.aliases?.[0] || table.name).slice(0, 64),
    definition: table.description?.slice(0, 1024) ?? "",
    table_id: table.id,
  };
}

export function primaryKeyCandidate(columns: TableColumnVO[]) {
  const keys = columns.filter((column) => column.primary_key);
  return keys.length === 1 ? keys[0]?.name : undefined;
}

export function relationCandidates(
  concepts: Concept[],
  joins: TableRelationVO[],
  relations: ConceptRelation[],
) {
  const byTable = new Map<string, Concept[]>();
  for (const concept of concepts) {
    const group = byTable.get(concept.table_id) ?? [];
    group.push(concept);
    byTable.set(concept.table_id, group);
  }
  const mapped = new Set(relations.map((relation) => relation.table_relation_id));
  const candidates: ConceptRelationInput[] = [];
  for (const join of joins) {
    const from = byTable.get(join.fact_table_id);
    const to = byTable.get(join.dimension_table_id);
    const cardinality = cardinalities.find((value) => value === join.cardinality);
    if (mapped.has(join.id) || from?.length !== 1 || to?.length !== 1 || !cardinality) continue;
    candidates.push({
      name: `${from[0]!.name} → ${to[0]!.name}`.slice(0, 64),
      definition: join.description?.slice(0, 1024) || tableRelationLabel(join),
      from_concept_id: from[0]!.id,
      to_concept_id: to[0]!.id,
      cardinality,
      table_relation_id: join.id,
    });
  }
  return candidates;
}
