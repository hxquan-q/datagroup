<script setup lang="ts">
import { computed } from "vue";

const props = defineProps<{ text: string; keyword: string; compact?: boolean }>();
const start = computed(() =>
  props.keyword ? props.text.toLowerCase().indexOf(props.keyword.toLowerCase()) : -1,
);
const end = computed(() => start.value + props.keyword.length);
const prefix = computed(() => {
  const before = props.text.slice(0, start.value);
  if (!props.compact) return before;
  const chars = Array.from(before);
  return chars.length > 5 ? "…" + chars.slice(-5).join("") : before;
});
</script>

<template>
  <span v-if="start >= 0"
    >{{ prefix
    }}<mark
      class="bg-transparent font-semibold text-[var(--brand-link)] underline decoration-1 underline-offset-2"
      >{{ text.slice(start, end) }}</mark
    >{{ text.slice(end) }}</span
  >
  <span v-else>{{ text }}</span>
</template>
