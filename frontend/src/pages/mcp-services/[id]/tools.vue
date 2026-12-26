<route lang="yaml">
meta:
  admin: true
</route>

<script setup lang="ts">
import type { McpServiceVO } from "~/api/mcp-service";
import ToolsTab from "~/components/mcp-service/ToolsTab.vue";

defineOptions({ inheritAttrs: false });
defineProps<{ serviceId: string; service: McpServiceVO | null }>();
defineEmits<{ refresh: [] }>();
</script>

<template>
  <ToolsTab :service-id="serviceId" :service="service" @refresh="$emit('refresh')" />
</template>
