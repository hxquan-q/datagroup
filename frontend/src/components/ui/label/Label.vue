<script setup lang="ts">
import type { LabelProps } from "reka-ui"
import type { HTMLAttributes } from "vue"
import { reactiveOmit } from "@vueuse/core"
import { Label } from "reka-ui"
import { cn } from "~/lib/utils"

const props = defineProps<LabelProps & { class?: HTMLAttributes["class"] }>()

const delegatedProps = reactiveOmit(props, "class")
</script>

<template>
  <Label
    data-slot="label"
    v-bind="delegatedProps"
    :class="cn('flex select-none items-center gap-2 text-body leading-5 text-text-secondary peer-disabled:cursor-not-allowed peer-disabled:opacity-60', props.class)"
  >
    <slot />
  </Label>
</template>
