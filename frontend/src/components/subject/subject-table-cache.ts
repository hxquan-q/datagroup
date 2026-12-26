import type { QueryClient } from "@tanstack/vue-query";
import { ontologyKeys, subjectKeys, workbenchKeys } from "~/api/query-keys";

export function invalidateSubjectLinks(client: QueryClient, subjectId: string, removed = false) {
  return Promise.all([
    client.invalidateQueries({ queryKey: subjectKeys.subject(subjectId) }),
    client.invalidateQueries({ queryKey: subjectKeys.lists() }),
    client.invalidateQueries({ queryKey: ontologyKeys.tables(subjectId) }),
    client.invalidateQueries({ queryKey: workbenchKeys.all }),
    ...(removed ? [client.invalidateQueries({ queryKey: ontologyKeys.joins(subjectId) })] : []),
  ]);
}
