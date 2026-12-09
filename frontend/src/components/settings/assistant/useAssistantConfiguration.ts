import { useQuery, useQueryClient, type QueryMeta } from "@tanstack/vue-query";
import { computed, inject, type InjectionKey } from "vue";
import { normalizeError, notifyError } from "~/api/http";
import { assistantChatKeys } from "~/api/query-keys";
import { useAuthStore } from "~/stores/auth";

export const assistantAccessFailure: InjectionKey<(status: 401 | 403) => void> =
  Symbol("assistantAccessFailure");

export function assistantPermissionStatus(error: unknown) {
  const { status } = normalizeError(error);
  return status === 401 || status === 403 ? status : undefined;
}

export function useAssistantConfiguration() {
  const queryClient = useQueryClient();
  const auth = useAuthStore();
  const rejectAccess = inject(assistantAccessFailure)!;
  const prefix = () => ["assistant-configuration", auth.user?.id] as const;

  function checkAccessError(error: unknown) {
    const status = assistantPermissionStatus(error);
    if (status) rejectAccess(status);
  }

  function report(error: unknown, fallback: string) {
    checkAccessError(error);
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
      queryFn: async () => {
        try {
          return await load();
        } catch (error) {
          checkAccessError(error);
          throw error;
        }
      },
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
