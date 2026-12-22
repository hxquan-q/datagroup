<script setup lang="ts">
import type { NumberFieldIncrementProps } from "reka-ui"
import type { HTMLAttributes } from "vue"
import { reactiveOmit } from "@vueuse/core"
import { Plus } from "@lucide/vue"
import { NumberFieldIncrement, useForwardProps } from "reka-ui"
import { cn } from "~/lib/utils"

const props = defineProps<NumberFieldIncrementProps & { class?: HTMLAttributes["class"] }>()

const delegatedProps = reactiveOmit(props, "class")

const forwarded = useForwardProps(delegatedProps)
</script>

<template>
  <NumberFieldIncrement
    data-slot="number-field-increment"
    v-bind="forwarded"
    :class="cn('absolute inset-y-0 right-0 flex w-8 items-center justify-center text-text-secondary transition-colors hover:text-brand-link disabled:cursor-not-allowed disabled:opacity-40 disabled:hover:text-text-secondary', props.class)"
  >
    <slot>
      <Plus class="size-3.5" />
    </slot>
  </NumberFieldIncrement>
</template>
