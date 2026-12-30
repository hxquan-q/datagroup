<script setup lang="ts">
import { ref, watch } from "vue";
import { useIntervalFn } from "@vueuse/core";
import { Check, LoaderCircle, X } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import type { AssistantToolEvent, AssistantTrace } from "~/api/assistantChat";
import { toolFailureReason } from "~/components/assistant/assistantFailure";
import { useAssistantToolLabel } from "~/components/assistant/assistantToolLabel";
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
const toolLabel = useAssistantToolLabel();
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

type Tool = Props["tools"][number];

/** A failed step that a later call of the same tool made up for. */
function recovered(tool: Tool, index: number) {
  return (
    tool.status === "failed" &&
    props.tools
      .slice(index + 1)
      .some((next) => next.name === tool.name && next.status === "succeeded")
  );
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
        v-for="(tool, index) in tools"
        :key="tool.id"
        :label="toolLabel(tool.name)"
        role="group"
        :aria-label="toolLabel(tool.name)"
        :status="tool.status ? 'complete' : 'active'"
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
          <X
            v-else
            :size="16"
            :class="{ 'text-destructive': !recovered(tool, index) }"
            aria-hidden="true"
          />
        </template>
        <div class="flex flex-wrap gap-x-3 gap-y-1 text-xs text-muted-foreground">
          <span>{{ t(`assistantChat.toolStatus.${tool.status ?? "running"}`) }}</span>
          <template v-if="tool.status === 'failed'">
            <span>{{ t(`assistantChat.toolFailure.${toolFailureReason(tool.error_code)}`) }}</span>
            <span v-if="recovered(tool, index)">{{ t("assistantChat.toolRecovered") }}</span>
          </template>
          <span v-if="tool.duration_ms !== undefined" class="tabular-nums">
            {{ t("assistantChat.toolDuration", { ms: tool.duration_ms }) }}
          </span>
        </div>
        <details v-if="tool.arguments || (tool.output && tool.status !== 'failed')" class="text-sm">
          <summary class="cursor-pointer">{{ t("assistantChat.toolDetails") }}</summary>
          <template v-if="tool.arguments">
            <p class="mt-2 text-xs">{{ t("assistantChat.toolArguments") }}</p>
            <pre
              class="max-h-44 overflow-auto whitespace-pre-wrap break-all rounded-md bg-muted p-2 text-xs"
              >{{ formatArguments(tool.arguments) }}</pre>
          </template>
          <template v-if="tool.output && tool.status !== 'failed'">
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
