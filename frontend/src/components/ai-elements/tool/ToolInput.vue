<script setup lang="ts">

import type { DynamicToolUIPart, ToolUIPart } from "./types"
import type { HTMLAttributes } from 'vue'
import { cn } from '~/lib/utils'
import { computed } from 'vue'
import { useI18n } from "vue-i18n"


type ToolPart = ToolUIPart | DynamicToolUIPart

interface Props extends /* @vue-ignore */ HTMLAttributes {
  input: ToolPart['input']
  class?: HTMLAttributes['class']
}

const props = defineProps<Props>()
const { t } = useI18n()

const formattedInput = computed(() => {
  return JSON.stringify(props.input, null, 2)
})
</script>

<template>
  <div
    :class="cn('space-y-2 overflow-hidden p-4', props.class)"
    v-bind="$attrs"
  >
    <h4
      class="font-medium text-muted-foreground text-xs uppercase tracking-wide"
    >
      {{ t("mcpService.toolTest.parameters") }}
    </h4>
    <div class="rounded-md bg-muted/50">
      <pre class="whitespace-pre-wrap break-all max-h-48 overflow-auto p-2">{{ formattedInput }}</pre>
    </div>
  </div>
</template>
