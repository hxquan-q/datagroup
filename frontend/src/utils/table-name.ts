import type { TermRelationVO } from "~/api/subject";

type NamedTable = { id?: string; schema?: string | null; name: string };

/** Display name of a table, prefixed with its schema so same-named tables stay distinguishable. */
export function qualifiedTableName(table: NamedTable) {
  return [table.schema, table.name].filter(Boolean).join(".");
}

/** A term may describe a whole table or a single field. */
export function qualifiedTermRelation(relation: TermRelationVO) {
  const table = qualifiedTableName({
    schema: relation.schema,
    name: relation.table_name || relation.table_id,
  });
  return relation.entity_type === "FIELD" && relation.field_name
    ? `${table}.${relation.field_name}`
    : table;
}

/** Qualified name of the table with `id` in `tables`; `fallback`, then the id, when it is not there. */
export function qualifiedTableNameById(
  id: string,
  tables: readonly NamedTable[],
  fallback?: string | null,
) {
  const table = tables.find((item) => item.id === id);
  return table ? qualifiedTableName(table) : fallback || id;
}
