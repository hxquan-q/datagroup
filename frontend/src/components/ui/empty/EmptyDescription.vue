<script setup lang="ts">
import type { HTMLAttributes } from "vue"
import { cn } from "~/lib/utils"

const props = defineProps<{
  class?: HTMLAttributes["class"]
}>()
</script>

<template>
  <p
    data-slot="empty-description"
    :class="cn('text-body leading-6 text-text-secondary [&>a]:text-brand-link [&>a]:underline-offset-4 [&>a:hover]:underline', props.class)"
  >
    <slot />
  </p>
</template>
