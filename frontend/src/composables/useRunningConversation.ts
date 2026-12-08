import { useDocumentVisibility } from "@vueuse/core";
import { ref, watch, type Ref } from "vue";
import { readAssistantConversation } from "~/api/assistantChat";

type Detail = Awaited<ReturnType<typeof readAssistantConversation>>;

/** Follows an already running server turn without taking ownership of its stream. */
export function useRunningConversation(
  id: Readonly<Ref<string | undefined>>,
  settled: (detail: Detail) => void,
) {
  const visibility = useDocumentVisibility();
  const failed = ref(false);
  const retryCount = ref(0);
  const interval = 3000;

  watch(
    [id, visibility, retryCount],
    ([target, visible, attempt], previous, onCleanup) => {
      failed.value = false;
      if (!target || visible !== "visible") return;
      const controller = new AbortController();
      let timer: ReturnType<typeof setTimeout>;
      let delay = interval;
      const isCurrent = () => !controller.signal.aborted && target === id.value;
      const check = async () => {
        try {
          const detail = await readAssistantConversation(target, controller.signal);
          if (!isCurrent()) return;
          if (detail.conversation.id !== target) throw new Error("Conversation identity mismatch");
          if (detail.turns.at(-1)?.status === "RUNNING") {
            timer = setTimeout(check, delay);
            delay = Math.min(delay * 2, 30_000);
          } else settled(detail);
        } catch {
          if (isCurrent()) failed.value = true;
        }
      };
      timer = setTimeout(check, attempt !== previous?.[2] ? 0 : interval);
      onCleanup(() => {
        controller.abort();
        clearTimeout(timer);
      });
    },
    { immediate: true },
  );

  return { failed, retry: () => retryCount.value++ };
}
