<script setup lang="ts">
import { ref, watch } from "vue";
import { useIntervalFn } from "@vueuse/core";
import { Check, ChevronDown, LoaderCircle, X } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import type { AssistantToolEvent, AssistantTrace } from "~/api/assistantChat";
import { ChainOfThoughtStep } from "~/components/ai-elements/chain-of-thought";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "~/components/ui/collapsible";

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
  <Collapsible v-if="reasoning || tools.length" v-model:open="open" class="min-w-0">
    <CollapsibleTrigger
      class="flex min-h-8 w-full items-center justify-between gap-3 rounded-sm text-start text-[13px] font-medium text-muted-foreground hover:text-foreground focus-visible:outline-2 focus-visible:outline-ring"
    >
      <span>
        {{ active ? t("assistantChat.thinking") : t("assistantChat.process") }}
        <span v-if="seconds" class="ms-2 font-normal tabular-nums">
          {{ t("assistantChat.thinkingTime", { seconds }) }}
        </span>
      </span>
      <ChevronDown
        :size="15"
        :class="{ 'rotate-180': open }"
        class="shrink-0 motion-safe:transition-transform"
        aria-hidden="true"
      />
    </CollapsibleTrigger>
    <CollapsibleContent class="my-1 space-y-3 border-s border-border ps-3">
      <p v-if="reasoning" class="break-words text-[13px] text-muted-foreground">
        {{ active ? t("assistantChat.reasoningProgress") : t("assistantChat.reasoningComplete") }}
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
        class="motion-reduce:animate-none [&>div:last-child]:min-w-0"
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
    </CollapsibleContent>
  </Collapsible>
  <p v-else-if="active" class="min-h-8 py-1.5 text-[13px] text-muted-foreground" role="status">
    {{ t("assistantChat.thinking") }}
  </p>
</template>
