<script setup lang="ts">
import { computed } from "vue";

const props = defineProps<{ value: unknown; mono?: boolean }>();
const text = computed(() => (props.value == null ? "—" : String(props.value)));
</script>

<template>
  <span class="block min-w-0 truncate" :class="{ 'font-mono text-xs': mono }" :title="text">
    {{ text }}
  </span>
</template>
