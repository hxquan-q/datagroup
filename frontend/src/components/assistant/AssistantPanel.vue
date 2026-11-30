<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from "vue";
import { useMediaQuery } from "@vueuse/core";
import { useAssistantPanelStore, clampPanelWidth } from "~/stores/assistant";
import AssistantChatBody from "./AssistantChatBody.vue";

const panel = useAssistantPanelStore();
const isPhone = useMediaQuery("(width < 768px)");

const dockWidth = computed(() =>
  clampPanelWidth(panel.width, typeof window === "undefined" ? 1280 : window.innerWidth),
);

const drag = ref<{ startX: number; startWidth: number } | null>(null);

function onHandlePointerDown(event: PointerEvent) {
  if (isPhone.value) return;
  drag.value = { startX: event.clientX, startWidth: dockWidth.value };
  panel.resizing = true;
  window.addEventListener("pointermove", onPointerMove);
  window.addEventListener("pointerup", onPointerUp, { once: true });
  event.preventDefault();
}

function onPointerMove(event: PointerEvent) {
  if (!drag.value) return;
  const delta = event.clientX - drag.value.startX;
  panel.setWidth(clampPanelWidth(drag.value.startWidth - delta, window.innerWidth));
}

function onPointerUp() {
  drag.value = null;
  panel.resizing = false;
  window.removeEventListener("pointermove", onPointerMove);
}

function onKeydown(event: KeyboardEvent) {
  if (event.key === "Escape") {
    if (panel.open) panel.setOpen(false);
    return;
  }
  if (!(event.metaKey || event.ctrlKey) || !event.shiftKey) return;
  if (event.key.toLowerCase() !== "a") return;
  const target = event.target as HTMLElement | null;
  if (
    target &&
    (target.isContentEditable || ["INPUT", "TEXTAREA", "SELECT"].includes(target.tagName))
  )
    return;
  event.preventDefault();
  panel.toggle();
}

onMounted(() => window.addEventListener("keydown", onKeydown));
onBeforeUnmount(() => {
  window.removeEventListener("keydown", onKeydown);
  window.removeEventListener("pointermove", onPointerMove);
});
</script>

<template>
  <template v-if="panel.open">
    <aside
      class="assistant-dock"
      :class="{ 'assistant-dock--overlay': isPhone, 'assistant-dock--resizing': panel.resizing }"
      :style="isPhone ? undefined : { width: `${dockWidth}px` }"
    >
      <div
        v-if="!isPhone"
        class="assistant-resize"
        role="separator"
        aria-orientation="vertical"
        :aria-label="''"
        @pointerdown="onHandlePointerDown"
      />
      <AssistantChatBody :open="panel.open" @close="panel.setOpen(false)" />
    </aside>
  </template>
</template>

<style scoped>
.assistant-dock {
  display: flex;
  flex-direction: row;
  flex-shrink: 0;
  height: 100%;
  min-height: 0;
  border-left: 1px solid var(--border);
  background: var(--background);
}

.assistant-dock--resizing {
  transition: none;
  user-select: none;
}

.assistant-resize {
  position: absolute;
  top: 0;
  bottom: 0;
  left: 0;
  width: 6px;
  cursor: col-resize;
  z-index: 2;
}

.assistant-resize:hover,
.assistant-dock--resizing .assistant-resize {
  background: color-mix(in srgb, var(--brand-primary) 18%, transparent);
}

.assistant-dock {
  position: relative;
}

.assistant-dock--overlay {
  position: fixed;
  inset: 0;
  width: 100% !important;
  z-index: 2000;
  border-left: none;
  animation: assistant-slide-in 160ms ease-out;
}

@keyframes assistant-slide-in {
  from {
    transform: translateX(24px);
    opacity: 0.6;
  }
  to {
    transform: translateX(0);
    opacity: 1;
  }
}

@media (prefers-reduced-motion: reduce) {
  .assistant-dock--overlay {
    animation: none;
  }
}
</style>
