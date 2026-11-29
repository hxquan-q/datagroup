<script setup lang="ts">
import ToolsTab from "~/components/mcp-service/ToolsTab.vue";

defineOptions({ inheritAttrs: false });
defineProps<{ serviceId: string }>();
defineEmits<{ refresh: [] }>();
</script>

<template>
  <ToolsTab :service-id="serviceId" @refresh="$emit('refresh')" />
</template>
