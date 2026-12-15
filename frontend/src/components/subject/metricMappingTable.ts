type RegisteredTable = { schema?: string | null; name: string };

/** Table-picker value of a schema and table name. */
export const mappingTableKey = (schema: string, name: string) => JSON.stringify([schema, name]);

/**
 * The registered table a table-picker value names. A selected option names its table exactly.
 * A typed name stays within the schema the row already has; a row without a schema takes the
 * only table of that name, else the one in the fact table's schema.
 */
export function resolveMappingTable<T extends RegisteredTable>(
  tables: readonly T[],
  value: string,
  rowSchema: string,
  factSchema: string,
): T | undefined {
  const selected = tables.find(
    (table) => mappingTableKey(table.schema ?? "", table.name) === value,
  );
  if (selected) return selected;
  const named = tables.filter((table) => table.name === value.trim());
  const schema = rowSchema.trim();
  if (schema) return named.find((table) => (table.schema ?? "") === schema);
  if (named.length === 1) return named[0];
  return named.find((table) => (table.schema ?? "") === factSchema.trim());
}
