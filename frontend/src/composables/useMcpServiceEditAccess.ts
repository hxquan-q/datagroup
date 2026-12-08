import { useQuery } from "@tanstack/vue-query";
import { computed, toValue, type MaybeRefOrGetter } from "vue";
import { normalizeError } from "~/api/error";
import { canManageMcpService } from "~/api/permission";
import { mcpReleaseKeys } from "~/api/query-keys";

/** Presentation only; every service mutation remains server-authorized. */
export function useMcpServiceEditAccess(serviceId: MaybeRefOrGetter<string>) {
  const query = useQuery({
    queryKey: computed(() => [...mcpReleaseKeys.check(toValue(serviceId)), "edit-access"] as const),
    queryFn: async ({ signal, queryKey: [, , id] }) => {
      try {
        return await canManageMcpService(id, signal);
      } catch (error) {
        if (normalizeError(error).status === 403) return false;
        throw error;
      }
    },
    staleTime: 0,
    retry: false,
    meta: { inlineError: true },
  });
  const editable = computed(
    () => query.data.value === true && !query.isFetching.value && !query.isError.value,
  );
  return { query, editable };
}
