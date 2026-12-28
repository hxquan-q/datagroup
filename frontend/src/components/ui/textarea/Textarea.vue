<script setup lang="ts">
import { useTemplateRef, type HTMLAttributes } from "vue"
import { useVModel } from "@vueuse/core"
import { useControlField } from "~/composables/useControlField"
import { cn } from "~/lib/utils"

const props = defineProps<{
  id?: string
  class?: HTMLAttributes["class"]
  defaultValue?: string | number
  modelValue?: string | number
}>()

const emits = defineEmits<{
  (e: "update:modelValue", payload: string | number): void
}>()

const modelValue = useVModel(props, "modelValue", emits, {
  passive: true,
  defaultValue: props.defaultValue,
})
const control = useTemplateRef<HTMLTextAreaElement>("control")
defineExpose({ focus: () => control.value?.focus() })
const field = useControlField(props)
</script>

<template>
  <textarea ref="control" v-bind="field" v-model="modelValue" :class="cn('flex min-h-16 w-full rounded-sm px-3 py-2 border border-input bg-background text-body text-foreground transition-[color,border-color,box-shadow] duration-200 placeholder:text-text-muted hover:border-border-strong focus-visible:border-primary focus-visible:outline-none focus-visible:ring-3 focus-visible:ring-primary/20 aria-invalid:border-destructive aria-invalid:ring-destructive/20 disabled:cursor-not-allowed disabled:bg-secondary disabled:opacity-60', props.class)" />
</template>
