import { useQuery } from "@tanstack/vue-query";
import { computed, toValue, type MaybeRefOrGetter } from "vue";
import { getMcpServiceAccess } from "~/api/mcp-service";
import { mcpAccessKeys } from "~/api/query-keys";

/**
 * Reads a service's key and access policy. The endpoint requires EDIT permission, so callers
 * enable the read only once edit access is confirmed; pages show their own failure state.
 */
export function useMcpServiceAccess(
  serviceId: MaybeRefOrGetter<string>,
  enabled: MaybeRefOrGetter<boolean>,
) {
  return useQuery({
    queryKey: computed(() => mcpAccessKeys.detail(toValue(serviceId))),
    queryFn: ({ signal, queryKey: [, id] }) => getMcpServiceAccess(id, signal),
    enabled: computed(() => toValue(enabled)),
    meta: { inlineError: true },
  });
}
