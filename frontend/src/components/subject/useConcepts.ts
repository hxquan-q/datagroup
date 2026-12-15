import { useQuery } from "@tanstack/vue-query";
import { allPages } from "~/api/http";
import { listConcepts } from "~/api/ontology";
import { ontologyKeys } from "~/api/query-keys";

/** `inlineError` marks a caller that shows the failure itself, so no global toast fires. */
export function useConcepts(
  subjectId: () => string,
  enabled: () => boolean = () => true,
  inlineError = false,
) {
  const query = useQuery({
    queryKey: () => ontologyKeys.concepts(subjectId()),
    queryFn: ({ queryKey: [, subject], signal }) =>
      allPages((page) => listConcepts(subject, page, 100, signal)),
    enabled,
    staleTime: 0,
    meta: { inlineError },
  });
  return query;
}
