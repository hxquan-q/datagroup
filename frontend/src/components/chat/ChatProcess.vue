<script setup lang="ts">
import { ref, watch } from "vue";
import { useIntervalFn } from "@vueuse/core";
import { Check, LoaderCircle, X } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import type { AssistantToolEvent, AssistantTrace } from "~/api/assistantChat";
import {
  ChainOfThought,
  ChainOfThoughtContent,
  ChainOfThoughtHeader,
  ChainOfThoughtStep,
} from "~/components/ai-elements/chain-of-thought";

const props = defineProps<{
  reasoning: string | null;
  tools: ReadonlyArray<AssistantToolEvent | AssistantTrace["tools"][number]>;
  active?: boolean;
}>();
const { t } = useI18n();
const open = ref(false);
const seconds = ref(0);
let startedAt = 0;
const { pause, resume } = useIntervalFn(
  () => {
    seconds.value = Math.floor((Date.now() - startedAt) / 1000);
  },
  1000,
  { immediate: false },
);

watch(
  () => props.active,
  (active) => {
    open.value = !!active;
    if (active) {
      startedAt = Date.now();
      seconds.value = 0;
      resume();
    } else pause();
  },
  { immediate: true },
);

function formatArguments(value: string) {
  try {
    return JSON.stringify(JSON.parse(value), null, 2);
  } catch {
    return value;
  }
}
</script>

<template>
  <ChainOfThought
    v-if="active || reasoning || tools.length"
    v-model="open"
    class="min-w-0 max-w-none rounded-lg border border-border px-3 py-2"
  >
    <ChainOfThoughtHeader class="min-h-7">
      {{ seconds ? t("assistantChat.thinkingTime", { seconds }) : t("assistantChat.process") }}
    </ChainOfThoughtHeader>
    <ChainOfThoughtContent>
      <p
        v-if="reasoning || (active && !tools.length)"
        class="whitespace-pre-wrap break-words text-sm text-muted-foreground"
      >
        {{ t("assistantChat.reasoningProgress") }}
      </p>
      <ChainOfThoughtStep
        v-for="tool in tools"
        :key="tool.id"
        :label="tool.name"
        :status="tool.status ? 'complete' : 'active'"
        :description="
          [
            t(`assistantChat.toolStatus.${tool.status || 'running'}`),
            tool.duration_ms === undefined
              ? null
              : t('assistantChat.toolDuration', { ms: tool.duration_ms }),
          ]
            .filter(Boolean)
            .join(' · ')
        "
        class="[&>div:last-child]:min-w-0"
      >
        <template #icon>
          <LoaderCircle v-if="!tool.status" :size="16" class="motion-safe:animate-spin" />
          <Check v-else-if="tool.status === 'succeeded'" :size="16" />
          <X v-else :size="16" class="text-destructive" />
        </template>
        <details v-if="tool.arguments || tool.output" class="text-sm">
          <summary class="cursor-pointer">{{ t("assistantChat.toolDetails") }}</summary>
          <template v-if="tool.arguments">
            <p class="mt-2 text-xs">{{ t("assistantChat.toolArguments") }}</p>
            <pre
              class="max-h-44 overflow-auto whitespace-pre-wrap break-all rounded-md bg-muted p-2 text-xs"
              >{{ formatArguments(tool.arguments) }}</pre>
          </template>
          <template v-if="tool.output">
            <p class="mt-2 text-xs">{{ t("assistantChat.toolResult") }}</p>
            <pre
              class="max-h-44 overflow-auto whitespace-pre-wrap break-all rounded-md bg-muted p-2 text-xs"
              >{{ tool.output }}</pre>
          </template>
        </details>
      </ChainOfThoughtStep>
    </ChainOfThoughtContent>
  </ChainOfThought>
</template>
