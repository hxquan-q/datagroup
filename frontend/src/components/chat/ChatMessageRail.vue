<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import type { AssistantTurn } from "~/api/assistantChat";

type RailTurn = Pick<AssistantTurn, "id" | "message" | "reply">;

const props = defineProps<{
  turns: readonly RailTurn[];
  activeId?: string;
}>();
const emit = defineEmits<{ select: [id: string] }>();

const messages = {
  en: {
    rail: "Message positions",
    jump: "Jump to message {index}",
    pending: "No answer yet",
  },
  zh: {
    rail: "消息定位",
    jump: "跳到第 {index} 轮",
    pending: "尚未回答",
  },
};
const { t } = useI18n<{ message: typeof messages.en }, keyof typeof messages>({
  useScope: "local",
  messages,
});

const scroll = ref<HTMLElement>();
const tip = ref<HTMLElement>();
const hovered = ref<string>();
const focused = ref<string>();
const placed = ref(false);
const tipPos = ref({ left: 0, top: 0 });
let observer: ResizeObserver | undefined;
let frame = 0;

const previewId = computed(() => hovered.value ?? focused.value);
const previewTurn = computed(() =>
  previewId.value ? props.turns.find(({ id }) => id === previewId.value) : undefined,
);
const tipStyle = computed(() => ({
  left: `${tipPos.value.left}px`,
  top: `${tipPos.value.top}px`,
  visibility: placed.value ? "visible" : "hidden",
}));

function collapse(value: string): string {
  return value.replace(/\s+/g, " ").trim();
}

function plainText(value: string | null | undefined): string {
  if (!value) return "";
  return value
    .replace(/```[\s\S]*?```/g, " ")
    .replace(/!\[([^\]]*)\]\([^)]*\)/g, "$1")
    .replace(/\[([^\]]*)\]\([^)]*\)/g, "$1")
    .replace(/<[^>]*>/g, " ")
    .replace(/`([^`]*)`/g, "$1")
    .replace(/^\s{0,3}(?:#{1,6}|>|[-*+]|\d+\.)\s+/gm, "")
    .replace(/[*_~]/g, "")
    .replace(/\s+/g, " ")
    .trim();
}

function replyText(turn: RailTurn): string {
  return turn.reply ? plainText(turn.reply) : t("pending");
}

function ariaLabel(turn: RailTurn, index: number): string {
  const question = collapse(turn.message);
  const base = t("jump", { index: index + 1 });
  return question ? `${base}: ${question.slice(0, 60)}` : base;
}

function onFocus(turn: RailTurn, event: FocusEvent) {
  const node = event.currentTarget as HTMLElement | null;
  focused.value = node?.matches(":focus-visible") ? turn.id : undefined;
}

function keepActiveVisible() {
  const container = scroll.value;
  if (!container || !container.clientHeight || !props.activeId) return;
  const item = container.querySelector<HTMLElement>(
    `[data-turn-id="${CSS.escape(props.activeId)}"]`,
  );
  if (!item) return;
  const view = container.getBoundingClientRect();
  const rect = item.getBoundingClientRect();
  if (rect.top < view.top) container.scrollTop -= view.top - rect.top + 8;
  else if (rect.bottom > view.bottom) container.scrollTop += rect.bottom - view.bottom + 8;
}

async function reposition() {
  const id = previewId.value;
  if (!id) return;
  await nextTick();
  const rail = scroll.value;
  if (!rail || !rail.clientWidth || !rail.clientHeight) {
    placed.value = false;
    return;
  }
  const button = rail.querySelector<HTMLElement>(`[data-turn-id="${CSS.escape(id)}"]`);
  const node = tip.value;
  if (!button || !node) return;
  const rect = button.getBoundingClientRect();
  // The parent hides the rail on narrow viewports; do not leave a floating card behind.
  if (!rect.width || !rect.height) {
    placed.value = false;
    return;
  }
  const width = node.offsetWidth;
  const height = node.offsetHeight;
  // Keep the card left of the ticks and inside the viewport.
  const left = Math.max(8, Math.min(rect.left - width - 8, window.innerWidth - width - 8));
  const top = Math.max(
    8,
    Math.min(rect.top + rect.height / 2 - height / 2, window.innerHeight - height - 8),
  );
  tipPos.value = { left, top };
  placed.value = true;
}

function onResize() {
  if (previewTurn.value) void reposition();
}

function onScroll() {
  if (!previewTurn.value || frame) return;
  frame = requestAnimationFrame(() => {
    frame = 0;
    void reposition();
  });
}

watch(previewTurn, (turn) => {
  placed.value = false;
  if (turn) void reposition();
});

watch(
  () => props.activeId,
  () => {
    void nextTick(keepActiveVisible);
  },
);

onMounted(() => {
  void nextTick(keepActiveVisible);
  window.addEventListener("resize", onResize);
  window.addEventListener("scroll", onScroll, { capture: true, passive: true });
  if (typeof ResizeObserver !== "undefined" && scroll.value) {
    observer = new ResizeObserver(() => {
      keepActiveVisible();
      if (previewTurn.value) void reposition();
    });
    observer.observe(scroll.value);
  }
});

onUnmounted(() => {
  window.removeEventListener("resize", onResize);
  window.removeEventListener("scroll", onScroll, { capture: true });
  if (frame) cancelAnimationFrame(frame);
  observer?.disconnect();
});
</script>

<template>
  <nav class="chat-message-rail" :aria-label="t('rail')">
    <div ref="scroll" class="rail-scroll">
      <div class="rail-list">
        <button
          v-for="(turn, index) in turns"
          :key="turn.id"
          type="button"
          class="rail-item"
          :data-turn-id="turn.id"
          :aria-current="turn.id === activeId ? 'true' : undefined"
          :aria-label="ariaLabel(turn, index)"
          @click="emit('select', turn.id)"
          @pointerenter="hovered = turn.id"
          @pointerleave="hovered = undefined"
          @focus="onFocus(turn, $event)"
          @blur="focused = undefined"
        >
          <span class="rail-tick" :class="{ 'is-active': turn.id === activeId }"></span>
        </button>
      </div>
    </div>
    <Teleport to="body">
      <div v-if="previewTurn" ref="tip" class="rail-tip" :style="tipStyle" aria-hidden="true">
        <p class="rail-tip-question">{{ collapse(previewTurn.message) }}</p>
        <p class="rail-tip-answer">{{ replyText(previewTurn) }}</p>
      </div>
    </Teleport>
  </nav>
</template>

<style scoped>
.chat-message-rail {
  width: 100%;
  height: 100%;
  min-height: 0;
}

.rail-scroll {
  display: flex;
  flex-direction: column;
  height: 100%;
  overflow-y: auto;
  overscroll-behavior: contain;
  scrollbar-width: none;
}

.rail-scroll::-webkit-scrollbar {
  display: none;
}

.rail-list {
  display: flex;
  flex-direction: column;
  align-items: center;
  width: 100%;
  margin-block: auto;
  padding-block: 8px;
}

.rail-item {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 100%;
  height: 20px;
  padding: 0;
  border: 0;
  border-radius: 6px;
  background: transparent;
  cursor: pointer;
}

.rail-item:focus-visible {
  outline: 2px solid var(--ep-color-primary);
  outline-offset: -2px;
}

.rail-tick {
  display: block;
  width: 10px;
  height: 2px;
  border-radius: 999px;
  background: var(--ep-border-color);
  transition:
    transform 140ms ease,
    background-color 140ms ease;
}

.rail-item:hover .rail-tick:not(.is-active) {
  background: var(--ep-text-color-secondary);
}

.rail-tick.is-active {
  transform: scaleX(2.2);
  background: var(--ep-color-primary);
}

.rail-tip {
  position: fixed;
  z-index: 3000;
  width: 17rem;
  max-width: calc(100vw - 3rem);
  padding: 8px 10px;
  border: 1px solid var(--ep-border-color-lighter);
  border-radius: 8px;
  background: var(--ep-bg-color-overlay);
  box-shadow: var(--ep-box-shadow-light);
  color: var(--ep-text-color-primary);
  pointer-events: none;
}

.rail-tip-question,
.rail-tip-answer {
  margin: 0;
  overflow-wrap: anywhere;
  font-size: 12px;
  line-height: 1.55;
}

.rail-tip-question {
  display: -webkit-box;
  overflow: hidden;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  line-clamp: 2;
  font-weight: 600;
}

.rail-tip-answer {
  display: -webkit-box;
  overflow: hidden;
  margin-block-start: 4px;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 3;
  line-clamp: 3;
  color: var(--ep-text-color-secondary);
}

@media (prefers-reduced-motion: reduce) {
  .rail-tick {
    transition: none;
  }
}
</style>
