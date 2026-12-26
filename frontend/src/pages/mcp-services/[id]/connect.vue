<route lang="yaml">
meta:
  admin: true
</route>

<script setup lang="ts">
import type { McpServiceVO } from "~/api/mcp-service";
import McpConnectClients from "~/components/mcp-service/McpConnectClients.vue";

defineOptions({ inheritAttrs: false });
defineProps<{
  serviceId: string;
  service: McpServiceVO | null;
  serviceRead: "loading" | "loaded" | "failed" | "inaccessible";
}>();
defineEmits<{ retry: [] }>();
</script>

<template>
  <McpConnectClients
    :service-id="serviceId"
    :service="service"
    :service-read="serviceRead"
    @retry="$emit('retry')"
  />
</template>
