<script setup lang="ts">
import type { HTMLAttributes } from 'vue'
import { cn } from '~/lib/utils'
import { computed, useSlots } from 'vue'

interface Props {
  class?: HTMLAttributes['class']
  duration?: number
}

const props = withDefaults(defineProps<Props>(), {
  duration: 2,
})

const slots = useSlots()
const textContent = computed(() => {
  const nodes = slots.default?.() ?? []
  return nodes.map(n => (typeof n.children === 'string' ? n.children : '')).join('')
})

const animationDuration = computed(() => `${props.duration}s`)
</script>

<template>
  <span
    :class="cn('xiaoai-shimmer inline-block bg-clip-text text-transparent', props.class)"
    :style="{ animationDuration }"
  >{{ textContent }}<slot v-if="!textContent" /></span>
</template>

<style>
.xiaoai-shimmer {
  background-image: linear-gradient(
    90deg,
    var(--color-muted-foreground, #888) 0%,
    var(--color-muted-foreground, #888) 40%,
    var(--color-background, #fff) 50%,
    var(--color-muted-foreground, #888) 60%,
    var(--color-muted-foreground, #888) 100%
  );
  background-size: 250% 100%;
  background-repeat: no-repeat;
  animation-name: xiaoai-shimmer-slide;
  animation-timing-function: linear;
  animation-iteration-count: infinite;
}

@keyframes xiaoai-shimmer-slide {
  0% { background-position: 100% 0; }
  100% { background-position: -100% 0; }
}
</style>
