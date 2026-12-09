import type { InvalidateQueryFilters, QueryClient } from "@tanstack/vue-query";
import { ontologyKeys, subjectKeys, workbenchKeys } from "~/api/query-keys";

export function invalidateSubjectLinks(client: QueryClient, subjectId: string, removed = false) {
  const keys: InvalidateQueryFilters[] = [
    {
      queryKey: subjectKeys.subject(subjectId),
      predicate: (query: { queryKey: readonly unknown[] }) =>
        query.queryKey[2] !== subjectKeys.tableAccess(subjectId)[2],
    },
    { queryKey: subjectKeys.lists() },
    { queryKey: ontologyKeys.tables(subjectId) },
    { queryKey: workbenchKeys.all },
    ...(removed ? [{ queryKey: ontologyKeys.joins(subjectId) }] : []),
  ];
  return Promise.all(keys.map((filter) => client.invalidateQueries(filter)));
}
