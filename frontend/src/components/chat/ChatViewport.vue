<script setup lang="ts">
import { nextTick, onMounted, ref, watch } from "vue";
import { useResizeObserver } from "@vueuse/core";
import { ArrowDown } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import { MessageAction } from "~/components/ai-elements/message";

const props = defineProps<{ busy: boolean; loading: boolean; empty: boolean }>();
const { t } = useI18n();
const viewport = ref<HTMLElement>();
const content = ref<HTMLElement>();
const nearLatest = ref(true);
const following = ref(true);
const latestThreshold = 32;

function measure() {
  const node = viewport.value;
  if (!node) return;
  nearLatest.value = node.scrollHeight - node.scrollTop - node.clientHeight <= latestThreshold;
}

function onScroll() {
  measure();
  following.value = nearLatest.value;
}

function showLatest() {
  const node = viewport.value;
  if (!node) return;
  node.scrollTop = node.scrollHeight;
  following.value = true;
  measure();
}

onMounted(showLatest);
watch(
  () => props.busy,
  (busy) => {
    if (busy && nearLatest.value) {
      following.value = true;
      void nextTick(showLatest);
    }
  },
);
useResizeObserver([viewport, content], () => {
  if (props.busy && following.value) showLatest();
  else measure();
});
</script>

<template>
  <div class="relative min-h-0 flex-1">
    <div
      ref="viewport"
      class="h-full overflow-y-auto overscroll-contain [scrollbar-gutter:stable_both-edges]"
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
    <MessageAction
      v-if="!nearLatest"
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
