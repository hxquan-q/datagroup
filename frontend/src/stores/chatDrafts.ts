import { defineStore } from "pinia";
import { shallowReactive, watch } from "vue";
import { useAuthStore } from "./auth";

interface ChatDraft {
  text: string;
  serviceId?: string;
}

/** Unsent questions live only in this tab, for the signed-in user. */
export const useChatDrafts = defineStore("chatDrafts", () => {
  const auth = useAuthStore();
  const drafts = shallowReactive(new Map<string, ChatDraft>());
  watch(
    () => auth.user?.id,
    () => drafts.clear(),
    { flush: "sync" },
  );
  return { drafts };
});
