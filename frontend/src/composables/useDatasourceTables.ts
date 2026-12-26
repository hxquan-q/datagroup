import { useQuery } from "@tanstack/vue-query";
import { computed } from "vue";
import { listTableColumns } from "~/api/column";
import { getDataSource } from "~/api/datasource";
import { allPages } from "~/api/http";
import { datasourceKeys, tableInfoKeys } from "~/api/query-keys";
import { listTableInfos } from "~/api/tableinfo";

export function useDatasourceDetail(
  datasourceId: () => string,
  enabled: () => boolean = () => true,
) {
  return useQuery({
    queryKey: () => datasourceKeys.detail(datasourceId()),
    queryFn: ({ signal }) => getDataSource(datasourceId(), signal),
    enabled: computed(() => enabled()),
  });
}

export function useDatasourceTables(datasourceId: () => string) {
  return useQuery({
    queryKey: () => tableInfoKeys.list(datasourceId()),
    queryFn: ({ signal }) =>
      allPages((page) => listTableInfos(datasourceId(), page, 100, undefined, signal)),
    staleTime: 0,
  });
}

// 一张表的字段一次取全：字段数、主键和搜索都在前端算，分页只负责显示
export function useTableColumns(datasourceId: () => string, tableId: () => string) {
  return useQuery({
    queryKey: () => tableInfoKeys.columns(datasourceId(), tableId()),
    queryFn: ({ signal }) =>
      allPages((page) => listTableColumns(datasourceId(), tableId(), page, 100, undefined, signal)),
    enabled: computed(() => Boolean(tableId())),
  });
}
