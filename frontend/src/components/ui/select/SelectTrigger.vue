<script setup lang="ts">
import type { SelectTriggerProps } from "reka-ui"
import type { HTMLAttributes } from "vue"
import { reactiveOmit } from "@vueuse/core"
import { ChevronDown } from "@lucide/vue"
import { SelectIcon, SelectTrigger, useForwardProps } from "reka-ui"
import { useControlField } from "~/composables/useControlField"
import { cn } from "~/lib/utils"

const props = defineProps<SelectTriggerProps & { id?: string; class?: HTMLAttributes["class"] }>()

const delegatedProps = reactiveOmit(props, "class")

const forwardedProps = useForwardProps(delegatedProps)
const field = useControlField(props)
</script>

<template>
  <SelectTrigger
    v-bind="{ ...forwardedProps, ...field }"
    :class="cn(
      'flex h-8 w-full items-center justify-between gap-2 whitespace-nowrap rounded-sm px-3 text-start md:h-7.5 data-[placeholder]:text-text-muted [&>span]:truncate border border-input bg-background text-body text-foreground transition-[color,border-color,box-shadow] duration-200 placeholder:text-text-muted hover:border-border-strong focus:border-primary focus:outline-none focus:ring-3 focus:ring-primary/20 aria-invalid:border-destructive aria-invalid:ring-destructive/20 disabled:cursor-not-allowed disabled:bg-secondary disabled:opacity-60',
      props.class,
    )"
  >
    <slot />
    <SelectIcon as-child>
      <ChevronDown class="w-4 h-4 opacity-50 shrink-0" />
    </SelectIcon>
  </SelectTrigger>
</template>
