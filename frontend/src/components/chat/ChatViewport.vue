<script setup lang="ts">
import { computed, nextTick, onMounted, ref, watch } from "vue";
import { useResizeObserver } from "@vueuse/core";
import { ArrowDown } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import type { AssistantTurn } from "~/api/assistantChat";
import { MessageAction } from "~/components/ai-elements/message";
import ChatMessageRail from "./ChatMessageRail.vue";

interface Props {
  busy: boolean;
  loading: boolean;
  empty: boolean;
  turns: readonly AssistantTurn[];
}
const props = defineProps<Props>();
const { t } = useI18n();
const viewport = ref<HTMLElement>();
const content = ref<HTMLElement>();
const nearLatest = ref(true);
const following = ref(true);
const activeId = ref<string>();
const railTurns = computed(() => (props.turns.length > 1 ? props.turns : undefined));
const latestThreshold = 32;
const turnScrollMargin = 16;
let anchors: HTMLElement[] = [];
let jump: { id: string; scrollTop: number } | undefined;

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
    railTurns.value && content.value
      ? Array.from(content.value.querySelectorAll<HTMLElement>("[data-chat-turn-id]"))
      : [];
  const jumpedId = jump?.id;
  if (jumpedId && !railTurns.value?.some(({ id }) => id === jumpedId)) jump = undefined;
  if (!anchors.length) activeId.value = undefined;
}

function onScroll() {
  measure();
  following.value = nearLatest.value && !jump;
}

function showLatest() {
  const node = viewport.value;
  if (!node) return;
  jump = undefined;
  node.scrollTop = node.scrollHeight;
  following.value = true;
  measure();
}

function jumpToTurn(id: string) {
  const node = viewport.value;
  const anchor = anchors.find((element) => element.dataset.chatTurnId === id);
  if (!node || !anchor) return;
  following.value = false;
  node.scrollTop +=
    anchor.getBoundingClientRect().top - node.getBoundingClientRect().top - turnScrollMargin;
  jump = { id, scrollTop: node.scrollTop };
  measure();
}

onMounted(() => {
  readAnchors();
  showLatest();
});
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
    if (jump || !(busy ? nearLatest.value : following.value)) return;
    following.value = true;
    void nextTick(showLatest);
  },
);
useResizeObserver([viewport, content], () => {
  if (props.busy && following.value) showLatest();
  else measure();
});
</script>

<template>
  <div class="chat-viewport relative min-h-0 flex-1">
    <div
      ref="viewport"
      class="h-full overflow-y-auto overscroll-contain [scrollbar-gutter:stable_both-edges]"
      :class="{ 'with-rail': railTurns }"
      role="log"
      tabindex="0"
      :aria-label="t('assistantChat.title')"
      :aria-busy="busy || loading"
      @scroll.passive="onScroll"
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
      class="absolute bottom-4 left-1/2 -translate-x-1/2 rounded-full bg-background shadow-sm"
      @click="showLatest"
    >
      <ArrowDown :size="17" />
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
    inset-block: 0.75rem;
    inset-inline-end: 0.875rem;
    display: flex;
    width: 2.5rem;
  }
}
</style>
