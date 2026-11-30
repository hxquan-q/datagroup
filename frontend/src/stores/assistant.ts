import { useLocalStorage } from "@vueuse/core";
import { defineStore } from "pinia";
import { computed, ref } from "vue";

export const ASSISTANT_PANEL_MIN = 340;
export const ASSISTANT_PANEL_MAX = 560;
export const ASSISTANT_PANEL_DEFAULT = 420;

export function clampPanelWidth(width: number, viewportWidth: number) {
  const max = Math.min(ASSISTANT_PANEL_MAX, Math.max(ASSISTANT_PANEL_MIN, viewportWidth - 480));
  return Math.min(Math.max(width, ASSISTANT_PANEL_MIN), max);
}

export const useAssistantPanelStore = defineStore("assistantPanel", () => {
  const open = useLocalStorage("xiaoai.assistant.panelOpen", false);
  const width = useLocalStorage("xiaoai.assistant.panelWidth", ASSISTANT_PANEL_DEFAULT);
  const resizing = ref(false);

  const isOpen = computed(() => open.value);

  function toggle() {
    open.value = !open.value;
  }

  function setOpen(value: boolean) {
    open.value = value;
  }

  function setWidth(value: number) {
    width.value = value;
  }

  return { open, width, resizing, isOpen, toggle, setOpen, setWidth };
});
