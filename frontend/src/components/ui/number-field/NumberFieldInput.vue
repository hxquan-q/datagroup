<script setup lang="ts">
import type { HTMLAttributes } from "vue"
import { NumberFieldInput } from "reka-ui"
import { useControlField } from "~/composables/useControlField"
import { cn } from "~/lib/utils"

const props = defineProps<{
  id?: string
  class?: HTMLAttributes["class"]
}>()
const field = useControlField(props)
</script>

<template>
  <NumberFieldInput
    v-bind="field"
    data-slot="number-field-input"
    :class="cn(
      'flex h-8 w-full min-w-0 rounded-sm border border-input bg-background px-3 text-center text-body text-foreground tabular-nums transition-[color,border-color,box-shadow] duration-200 placeholder:text-text-muted hover:border-border-strong focus-visible:border-primary focus-visible:outline-none focus-visible:ring-3 focus-visible:ring-primary/20 aria-invalid:border-destructive aria-invalid:ring-destructive/20 disabled:cursor-not-allowed disabled:bg-secondary disabled:opacity-60 md:h-7.5',
      props.class,
    )"
  />
</template>
