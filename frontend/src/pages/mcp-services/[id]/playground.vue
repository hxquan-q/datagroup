<route lang="yaml">
meta:
  admin: true
</route>

<script setup lang="ts">
import PlaygroundTab from "~/components/mcp-service/PlaygroundTab.vue";

defineOptions({ inheritAttrs: false });
defineProps<{ serviceId: string }>();
defineEmits<{ refresh: [] }>();
</script>

<template>
  <PlaygroundTab :service-id="serviceId" @refresh="$emit('refresh')" />
</template>
