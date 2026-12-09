<script setup lang="ts">
import { computed } from "vue";

const props = defineProps<{ value: unknown; mono?: boolean; wrapOnMobile?: boolean }>();
const text = computed(() => (props.value == null ? "—" : String(props.value)));
</script>

<template>
  <span
    class="block min-w-0 truncate"
    :class="{ 'font-mono text-xs': mono, 'list-cell-text--wrap-mobile': wrapOnMobile }"
    :title="text"
  >
    {{ text }}
  </span>
</template>

<style scoped>
@media (width < 768px) {
  .list-cell-text--wrap-mobile {
    overflow-wrap: anywhere;
    white-space: normal;
  }
}
</style>
