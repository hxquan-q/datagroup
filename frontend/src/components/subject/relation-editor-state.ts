import type { TableRelationPayload, TableRelationVO } from "~/api/table-relation";

export const REL_CARDINALITIES = [
  "MANY_TO_ONE",
  "ONE_TO_ONE",
  "ONE_TO_MANY",
  "MANY_TO_MANY",
] as const;

export const REL_ENDPOINTS = {
  fact: { table: "fact_table_id", column: "fact_column" },
  dimension: { table: "dimension_table_id", column: "dimension_column" },
} as const;

export type RelationSide = keyof typeof REL_ENDPOINTS;

export function relationDraft(row: TableRelationVO | null): TableRelationPayload {
  if (!row) return { cardinality: "MANY_TO_ONE" };
  return {
    fact_table_id: row.fact_table_id,
    fact_column: row.fact_column,
    dimension_table_id: row.dimension_table_id,
    dimension_column: row.dimension_column,
    cardinality: row.cardinality,
    owner: row.owner,
    description: row.description ?? undefined,
  };
}

export function changeRelationTable(
  draft: TableRelationPayload,
  side: RelationSide,
  table: string,
): TableRelationPayload {
  const keys = REL_ENDPOINTS[side];
  return draft[keys.table] === table
    ? draft
    : { ...draft, [keys.table]: table, [keys.column]: undefined };
}

export function relationPayload(
  draft: TableRelationPayload,
  row: TableRelationVO | null,
): TableRelationPayload {
  if (!row) return { ...draft };
  return {
    fact_column: draft.fact_column,
    dimension_column: draft.dimension_column,
    cardinality: draft.cardinality,
    owner: draft.owner,
    description: draft.description,
  };
}

export function relationFieldAllowed(
  choice: string | undefined,
  saved: string | undefined,
  options: readonly { name: string }[] | undefined,
) {
  return Boolean(choice && (choice === saved || options?.some(({ name }) => name === choice)));
}
