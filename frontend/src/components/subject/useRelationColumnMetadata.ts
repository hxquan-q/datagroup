import { computed } from "vue";
import { useQueries } from "@tanstack/vue-query";
import { listRelationColumns, type RelationColumnVO } from "~/api/table-relation";
import { relationColumnKeys } from "~/api/query-keys";

export function useRelationColumnMetadata(subjectId: () => string, tableIds: () => string[]) {
  const columnQueries = useQueries({
    queries: () => {
      const subject = subjectId();
      return tableIds().map((tableId) => ({
        queryKey: relationColumnKeys.table(subject, tableId),
        queryFn: ({ signal }: { signal: AbortSignal }) =>
          listRelationColumns(subject, tableId, signal),
        select: (columns: RelationColumnVO[]) => ({
          tableId,
          fields: new Map(columns.map((column) => [column.name, column])),
        }),
      }));
    },
  });
  return computed(
    () =>
      new Map(
        columnQueries.value.flatMap(({ data }) =>
          data ? [[data.tableId, data.fields] as const] : [],
        ),
      ),
  );
}
