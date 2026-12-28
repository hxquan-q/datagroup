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

interface Props {
  reasoning: string | null;
  tools: ReadonlyArray<AssistantToolEvent | AssistantTrace["tools"][number]>;
  active?: boolean;
  defaultOpen?: boolean;
}
const props = withDefaults(defineProps<Props>(), { defaultOpen: undefined });
const emit = defineEmits<{ toggle: [open: boolean] }>();
const { t } = useI18n();
const open = ref(props.defaultOpen ?? false);
// Once the reader opens or closes the block, streaming updates leave it alone.
let userOwned = props.defaultOpen !== undefined;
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
    if (!userOwned) open.value = !!active;
    if (active) {
      startedAt = Date.now();
      seconds.value = 0;
      resume();
    } else pause();
  },
  { immediate: true },
);

function onToggle(value: boolean) {
  userOwned = true;
  open.value = value;
  emit("toggle", value);
}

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
    v-if="tools.length || (active && reasoning)"
    :model-value="open"
    class="min-w-0 max-w-none space-y-0"
    @update:model-value="onToggle"
  >
    <ChainOfThoughtHeader
      class="min-h-8 gap-3 rounded-sm text-body font-medium focus-visible:outline-2 focus-visible:outline-ring"
    >
      {{ active ? t("assistantChat.thinking") : t("assistantChat.process") }}
      <span v-if="seconds" class="ms-2 font-normal tabular-nums">
        {{ t("assistantChat.thinkingTime", { seconds }) }}
      </span>
    </ChainOfThoughtHeader>
    <ChainOfThoughtContent class="my-1 space-y-3 border-s border-border ps-3">
      <p
        v-if="active && reasoning && !tools.length"
        class="break-words text-body text-muted-foreground"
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
        class="motion-reduce:animate-none [&>div:last-child]:min-w-0"
      >
        <template #icon>
          <LoaderCircle
            v-if="!tool.status"
            :size="16"
            class="motion-safe:animate-spin"
            aria-hidden="true"
          />
          <Check v-else-if="tool.status === 'succeeded'" :size="16" aria-hidden="true" />
          <X v-else :size="16" class="text-destructive" aria-hidden="true" />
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
  <p v-else-if="active" class="min-h-8 py-1.5 text-body text-muted-foreground" role="status">
    {{ t("assistantChat.thinking") }}
  </p>
</template>
