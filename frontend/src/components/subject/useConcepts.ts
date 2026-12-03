import { useQuery } from "@tanstack/vue-query";
import { allPages } from "~/api/http";
import { listConcepts } from "~/api/ontology";
import { ontologyKeys } from "~/api/query-keys";

export function useConcepts(subjectId: () => string, enabled: () => boolean = () => true) {
  const query = useQuery({
    queryKey: () => ontologyKeys.concepts(subjectId()),
    queryFn: ({ queryKey: [, subject], signal }) =>
      allPages((page) => listConcepts(subject, page, 100, signal)),
    enabled,
    staleTime: 0,
  });
  return query;
}
