import { defineStore } from "pinia";
import { shallowReactive, watch } from "vue";
import { useTabWork } from "~/plugins/lazy-load";
import { useAuthStore } from "./auth";

interface ChatDraft {
  text: string;
  serviceId?: string;
  subjectId?: string;
  awaitingService?: boolean;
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
  useTabWork(() => drafts.size > 0);
  return { drafts };
});
