import { useQuery, useQueryClient, type QueryMeta } from "@tanstack/vue-query";
import { computed } from "vue";
import { notifyError } from "~/api/http";
import { assistantChatKeys } from "~/api/query-keys";
import { useAuthStore } from "~/stores/auth";

export function useAssistantConfiguration() {
  const queryClient = useQueryClient();
  const auth = useAuthStore();
  const prefix = () => ["assistant-configuration", auth.user?.id] as const;

  function report(error: unknown, fallback: string) {
    notifyError(error, fallback);
  }

  function useResource<T>(
    resource: "providers" | "models" | "settings" | "settings-chat" | "settings-platform",
    load: () => Promise<T>,
    meta?: QueryMeta,
  ) {
    return useQuery({
      meta,
      queryKey: computed(() => [...prefix(), resource]),
      queryFn: () => load(),
    });
  }

  async function refreshConfiguration() {
    await Promise.all([
      queryClient.invalidateQueries({ queryKey: prefix() }),
      queryClient.invalidateQueries({ queryKey: assistantChatKeys.all }),
    ]);
  }

  return { useResource, refreshConfiguration, report };
}
