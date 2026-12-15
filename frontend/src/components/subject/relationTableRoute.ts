/** Datasource tables page with the table `tableId` selected and its `column` highlighted. */
export function relationColumnRoute(datasourceId: string, tableId: string, column: string) {
  return {
    path: "/datasources/" + encodeURIComponent(datasourceId) + "/tables",
    query: { table: tableId, column },
  };
}
