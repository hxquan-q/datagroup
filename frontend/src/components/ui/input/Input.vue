<script setup lang="ts">
import { useTemplateRef, type HTMLAttributes } from "vue"
import { useVModel } from "@vueuse/core"
import { useControlField } from "~/composables/useControlField"
import { cn } from "~/lib/utils"

const props = defineProps<{
  defaultValue?: string | number
  modelValue?: string | number
  id?: string
  class?: HTMLAttributes["class"]
}>()

const emits = defineEmits<{
  (e: "update:modelValue", payload: string | number): void
}>()

const modelValue = useVModel(props, "modelValue", emits, {
  passive: true,
  defaultValue: props.defaultValue,
})
const control = useTemplateRef<HTMLInputElement>("control")
defineExpose({ focus: () => control.value?.focus() })
const field = useControlField(props)
</script>

<template>
  <input ref="control" v-bind="field" v-model="modelValue" :class="cn('flex h-8 w-full min-w-0 rounded-sm px-3 py-1 md:h-7.5 file:border-0 file:bg-transparent file:text-body file:font-medium border border-input bg-background text-body text-foreground transition-[color,border-color,box-shadow] duration-200 placeholder:text-text-muted hover:border-border-strong focus-visible:border-primary focus-visible:outline-none focus-visible:ring-3 focus-visible:ring-primary/20 aria-invalid:border-destructive aria-invalid:ring-destructive/20 disabled:cursor-not-allowed disabled:bg-secondary disabled:opacity-60', props.class)">
</template>
