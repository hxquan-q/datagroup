type RelationLink = { key: string; factTableId: string; dimensionTableId: string };

export function oneHopFocus(tableId: string, edges: readonly RelationLink[]) {
  if (!tableId) return null;
  const tables = new Set([tableId]);
  const links = new Set<string>();
  for (const edge of edges) {
    if (edge.factTableId !== tableId && edge.dimensionTableId !== tableId) continue;
    tables.add(edge.factTableId);
    tables.add(edge.dimensionTableId);
    links.add(edge.key);
  }
  return { tables, links };
}
