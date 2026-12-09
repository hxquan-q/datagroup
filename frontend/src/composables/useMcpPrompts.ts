import { useQuery } from "@tanstack/vue-query";
import { computed, toValue, type MaybeRefOrGetter } from "vue";
import { listPrompts } from "~/api/mcp-prompt";
import { mcpPromptKeys } from "~/api/query-keys";

/** The service navigation badge and directory describe the same confirmed draft read. */
export function useMcpPrompts(serviceId: MaybeRefOrGetter<string>) {
  return useQuery({
    queryKey: computed(() => mcpPromptKeys.list(toValue(serviceId))),
    queryFn: async ({ queryKey: [, id], signal }) => {
      const prompts = await listPrompts(id, signal);
      if (!Array.isArray(prompts)) throw new TypeError("Invalid prompt directory response");
      return prompts;
    },
    retryOnMount: false,
    meta: { inlineError: true },
  });
}
