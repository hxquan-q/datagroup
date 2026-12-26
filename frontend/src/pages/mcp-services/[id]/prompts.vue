<route lang="yaml">
meta:
  admin: true
</route>

<script setup lang="ts">
import PromptsTab from "~/components/mcp-service/PromptsTab.vue";

defineOptions({ inheritAttrs: false });
defineProps<{ serviceId: string }>();
defineEmits<{ refresh: [] }>();
</script>

<template>
  <PromptsTab :service-id="serviceId" @refresh="$emit('refresh')" />
</template>
