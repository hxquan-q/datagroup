<script setup lang="ts">
import type { NumberFieldDecrementProps } from "reka-ui"
import type { HTMLAttributes } from "vue"
import { reactiveOmit } from "@vueuse/core"
import { Minus } from "@lucide/vue"
import { NumberFieldDecrement, useForwardProps } from "reka-ui"
import { cn } from "~/lib/utils"

const props = defineProps<NumberFieldDecrementProps & { class?: HTMLAttributes["class"] }>()

const delegatedProps = reactiveOmit(props, "class")

const forwarded = useForwardProps(delegatedProps)
</script>

<template>
  <NumberFieldDecrement
    data-slot="number-field-decrement"
    v-bind="forwarded"
    :class="cn('absolute inset-y-0 left-0 flex w-8 items-center justify-center text-text-secondary transition-colors hover:text-brand-link disabled:cursor-not-allowed disabled:opacity-40 disabled:hover:text-text-secondary', props.class)"
  >
    <slot>
      <Minus class="size-3.5" />
    </slot>
  </NumberFieldDecrement>
</template>
