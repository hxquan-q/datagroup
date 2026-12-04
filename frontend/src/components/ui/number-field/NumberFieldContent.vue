<script setup lang="ts">
import type { HTMLAttributes } from "vue"
import { cn } from "~/lib/utils"

const props = defineProps<{
  class?: HTMLAttributes["class"]
}>()
</script>

<template>
  <div
    data-slot="number-field-content"
    :class="cn(
      'relative has-[[data-slot=number-field-decrement]]:[&>[data-slot=number-field-input]]:pl-8 has-[[data-slot=number-field-increment]]:[&>[data-slot=number-field-input]]:pr-8',
      props.class,
    )"
  >
    <slot />
  </div>
</template>
