import { useEventListener, useLocalStorage, useMediaQuery, useWindowSize } from "@vueuse/core";
import { computed, ref, watch, type Ref } from "vue";

export const defaultDockWidth = 420;
export const minDockWidth = 360;
export const maxDockWidth = 600;
export const assistantWorkspaceChange = "assistant-workspace-change";
export const assistantDockLaunch = "assistant-dock-launch";

export interface AssistantDockLaunchPayload {
  prompt: string;
  startNew?: boolean;
}

export function dockWidthLimit(viewport: number) {
  return Math.max(minDockWidth, Math.min(maxDockWidth, viewport - 640));
}

export function clampDockWidth(width: number, limit = maxDockWidth) {
  return Math.min(
    limit,
    Math.max(minDockWidth, Number.isFinite(width) ? Math.round(width) : defaultDockWidth),
  );
}

export function isDockShortcut(
  event: Pick<
    KeyboardEvent,
    | "key"
    | "metaKey"
    | "ctrlKey"
    | "altKey"
    | "shiftKey"
    | "repeat"
    | "isComposing"
    | "defaultPrevented"
  >,
) {
  return (
    !event.defaultPrevented &&
    !event.isComposing &&
    !event.repeat &&
    event.metaKey !== event.ctrlKey &&
    !event.altKey &&
    !event.shiftKey &&
    event.key.toLowerCase() === "k"
  );
}

export function useAssistantDock(available: Readonly<Ref<boolean>>) {
  const open = ref(false);
  const mobile = useMediaQuery("(width < 1024px)");
  const savedWidth = useLocalStorage("xiaoai.assistant.dockWidth", defaultDockWidth);
  const { width: viewport } = useWindowSize();
  const limit = computed(() => dockWidthLimit(viewport.value));
  const width = computed(() => clampDockWidth(savedWidth.value, limit.value));

  function toggle() {
    if (available.value) open.value = !open.value;
  }

  watch(available, (value) => {
    if (!value) open.value = false;
  });
  useEventListener("keydown", (event) => {
    if (!available.value || !isDockShortcut(event)) return;
    event.preventDefault();
    toggle();
  });

  return {
    open,
    mobile,
    width,
    limit,
    toggle,
    resize: (value: number) => {
      savedWidth.value = clampDockWidth(value, limit.value);
    },
  };
}
