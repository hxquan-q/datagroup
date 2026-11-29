<script setup lang="ts">
import DebugPublishTab from "~/components/mcp-service/DebugPublishTab.vue";
import type { McpServiceVO } from "~/api/mcp-service";

defineOptions({ inheritAttrs: false });
defineProps<{ serviceId: string; service: McpServiceVO | null }>();
defineEmits<{ refresh: [] }>();
</script>

<template>
  <DebugPublishTab :service-id="serviceId" :service="service" @refresh="$emit('refresh')" />
</template>
