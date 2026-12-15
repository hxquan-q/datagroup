import type { TableInfoVO } from "~/api/subject";

/**
 * Datasource tables page with the table `tableId` selected and its `column` highlighted. The
 * datasource comes from the table in `tables`, else `fallbackDatasourceId`.
 */
export function relationColumnRoute(
  tables: readonly TableInfoVO[],
  fallbackDatasourceId: string,
  tableId: string,
  column: string,
) {
  const datasourceId =
    tables.find((table) => table.id === tableId)?.datasource_id || fallbackDatasourceId;
  return {
    path: "/datasources/" + encodeURIComponent(datasourceId) + "/tables",
    query: { table: tableId, column },
  };
}
