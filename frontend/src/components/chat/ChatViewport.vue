<script setup lang="ts">
import { computed, nextTick, onMounted, ref, watch } from "vue";
import { useResizeObserver } from "@vueuse/core";
import { ArrowDown } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import type { AssistantTurn } from "~/api/assistantChat";
import MessageAction from "~/components/ai-elements/message/MessageAction.vue";
import ChatMessageRail from "./ChatMessageRail.vue";

interface Props {
  busy: boolean;
  loading: boolean;
  empty: boolean;
  turns: readonly AssistantTurn[];
  targetQuestion?: { turnId: string };
  scrollId?: string;
  hideNavigation?: boolean;
  label?: string;
}
const props = defineProps<Props>();
const { t } = useI18n();
const viewport = ref<HTMLElement>();
const content = ref<HTMLElement>();
const nearLatest = ref(true);
const following = ref(true);
const activeId = ref<string>();
const railTurns = computed(() =>
  !props.hideNavigation && props.turns.length > 1 ? props.turns : undefined,
);
const latestThreshold = 32;
const turnScrollMargin = 16;
const scrollableOverflow = new Set(["auto", "scroll", "overlay"]);
let anchors: HTMLElement[] = [];
let jump: { id: string; scrollTop: number } | undefined;
let lastTop = 0;
let lastDistance = 0;
// After a reply lands, its saved copy and async renderers can still grow; keep the
// latest reply in view until the reader interacts or stops following.
let settling = false;
let locatingQuestion = false;

function measure() {
  const node = viewport.value;
  if (!node) return;
  const { scrollTop, scrollHeight, clientHeight } = node;
  nearLatest.value = scrollHeight - scrollTop - clientHeight <= latestThreshold;
  if (!anchors.length) return;

  if (jump?.scrollTop === scrollTop) {
    activeId.value = jump.id;
    return;
  }
  jump = undefined;
  if (nearLatest.value && scrollHeight > clientHeight) {
    activeId.value = anchors.at(-1)?.dataset.chatTurnId;
    return;
  }

  // Turn heights vary with Markdown and query results; find the last start above the reading line.
  const readingLine = node.getBoundingClientRect().top + turnScrollMargin + 1;
  let start = 0;
  let end = anchors.length;
  while (start < end) {
    const middle = Math.floor((start + end) / 2);
    if (anchors[middle]!.getBoundingClientRect().top <= readingLine) start = middle + 1;
    else end = middle;
  }
  activeId.value = anchors[Math.max(0, start - 1)]?.dataset.chatTurnId;
}

function readAnchors() {
  anchors =
    (railTurns.value || props.targetQuestion) && content.value
      ? Array.from(content.value.querySelectorAll<HTMLElement>("[data-chat-turn-id]"))
      : [];
  const jumpedId = jump?.id;
  if (jumpedId && !props.turns.some(({ id }) => id === jumpedId)) jump = undefined;
  if (!anchors.length) activeId.value = undefined;
}

// Nested blocks such as tool details scroll on their own; wheel gestures inside them
// do not mean the reader wants to leave the latest reply.
function nestedCanScrollUp(target: EventTarget | null, node: HTMLElement) {
  let element = target instanceof Element ? target : null;
  while (element && element !== node) {
    if (
      element instanceof HTMLElement &&
      element.scrollTop > 0 &&
      element.scrollHeight > element.clientHeight + 1 &&
      scrollableOverflow.has(getComputedStyle(element).overflowY)
    )
      return true;
    element = element.parentElement;
  }
  return false;
}

function onScroll() {
  const node = viewport.value;
  if (!node) return;
  measure();
  const { scrollTop, scrollHeight, clientHeight } = node;
  const distance = scrollHeight - scrollTop - clientHeight;
  if (jump) {
    following.value = false;
  } else if (scrollTop < lastTop - 1 && distance > lastDistance + 1) {
    // A shrinking document or a taller viewport moves scrollTop without growing the distance.
    following.value = false;
  } else if (nearLatest.value && scrollTop > lastTop) {
    following.value = true;
  }
  lastTop = scrollTop;
  lastDistance = distance;
}

function onWheel(event: WheelEvent) {
  const node = viewport.value;
  if (!node) return;
  stopPositioning();
  if (event.deltaY >= 0 || Math.abs(event.deltaY) < Math.abs(event.deltaX)) return;
  if (node.scrollTop <= 0 || nestedCanScrollUp(event.target, node)) return;
  following.value = false;
}

function onKeydown(event: KeyboardEvent) {
  const node = viewport.value;
  if (!node) return;
  stopPositioning();
  const key = event.key;
  if (key !== "ArrowUp" && key !== "PageUp" && key !== "Home" && !(key === " " && event.shiftKey))
    return;
  const target = event.target;
  if (
    target instanceof HTMLElement &&
    (target.isContentEditable || ["INPUT", "TEXTAREA", "SELECT"].includes(target.tagName))
  )
    return;
  if (node.scrollTop <= 0 || nestedCanScrollUp(target, node)) return;
  following.value = false;
}

function stopPositioning() {
  settling = false;
  locatingQuestion = false;
}

function showLatest() {
  const node = viewport.value;
  if (!node) return;
  locatingQuestion = false;
  jump = undefined;
  node.scrollTop = node.scrollHeight;
  following.value = true;
  measure();
  lastTop = node.scrollTop;
  lastDistance = node.scrollHeight - node.scrollTop - node.clientHeight;
}

function jumpToTurn(id: string, fromSearch = false) {
  const node = viewport.value;
  const anchor = anchors.find((element) => element.dataset.chatTurnId === id);
  if (!node || !anchor) return;
  locatingQuestion = fromSearch;
  following.value = false;
  node.scrollTop +=
    anchor.getBoundingClientRect().top - node.getBoundingClientRect().top - turnScrollMargin;
  jump = { id, scrollTop: node.scrollTop };
  measure();
}

onMounted(() => {
  readAnchors();
  showLatest();
  if (props.targetQuestion) jumpToTurn(props.targetQuestion.turnId, true);
});
watch(
  () => props.targetQuestion,
  (target) => {
    locatingQuestion = false;
    if (!target) return;
    readAnchors();
    jumpToTurn(target.turnId, true);
  },
  { flush: "post" },
);
watch(
  railTurns,
  () => {
    readAnchors();
    measure();
  },
  { flush: "post" },
);
watch(
  () => props.busy,
  (busy) => {
    stopPositioning();
    if (jump || !(busy ? nearLatest.value : following.value)) return;
    following.value = true;
    settling = !busy;
    void nextTick(showLatest);
  },
);
watch(following, (value) => {
  if (!value) settling = false;
});
useResizeObserver([viewport, content], () => {
  if (locatingQuestion && props.targetQuestion) jumpToTurn(props.targetQuestion.turnId, true);
  else if ((props.busy || settling) && following.value) showLatest();
  else measure();
});
</script>

<template>
  <div class="chat-viewport relative min-h-0 flex-1">
    <div
      :id="scrollId"
      ref="viewport"
      class="h-full overflow-y-auto overscroll-contain [scrollbar-gutter:stable_both-edges] max-md:pr-3"
      :class="{ 'with-rail': railTurns }"
      role="log"
      tabindex="0"
      :aria-label="label || t('assistantChat.title')"
      :aria-busy="busy || loading"
      @scroll.passive="onScroll"
      @wheel.passive="onWheel"
      @keydown="onKeydown"
      @pointerdown="stopPositioning"
    >
      <div ref="content" :class="{ 'grid min-h-full place-items-center': empty }">
        <slot />
      </div>
    </div>
    <div v-if="railTurns" class="message-rail">
      <ChatMessageRail :turns="railTurns" :active-id="activeId" @select="jumpToTurn" />
    </div>
    <MessageAction
      v-if="!nearLatest || (busy && !following)"
      :label="t('assistantChat.scrollToLatest')"
      variant="outline"
      size="icon"
      class="jump-latest absolute right-1 bottom-4 rounded-full bg-background"
      @click="showLatest"
    >
      <ArrowDown :size="16" :stroke-width="1.75" aria-hidden="true" />
    </MessageAction>
  </div>
</template>

<style scoped>
.chat-viewport {
  container: chat-viewport / inline-size;
}

.message-rail {
  display: none;
}

@container chat-viewport (min-width: 40rem) {
  .with-rail {
    padding-inline: 3.5rem;
  }

  .message-rail {
    position: absolute;
    z-index: 1;
    inset-block: 0.75rem 3.5rem;
    inset-inline-end: 0.875rem;
    display: flex;
    width: 2.5rem;
  }

  .message-rail + .jump-latest {
    right: 1.25rem;
  }
}
</style>
