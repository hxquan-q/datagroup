<route lang="yaml">
meta:
  admin: true
</route>

<script setup lang="ts">
import type { McpServiceVO } from "~/api/mcp-service";
import McpConnectClients from "~/components/mcp-service/McpConnectClients.vue";
import type { ToolDraftAccess } from "~/components/mcp-service/tool-draft-access";

defineOptions({ inheritAttrs: false });
defineProps<{
  serviceId: string;
  service: McpServiceVO | null;
  serviceRead: "loading" | "loaded" | "failed" | "inaccessible";
  draftAccess: ToolDraftAccess;
}>();
defineEmits<{ retry: [] }>();
</script>

<template>
  <McpConnectClients
    :service-id="serviceId"
    :service="service"
    :service-read="serviceRead"
    :draft-access="draftAccess"
    @retry="$emit('retry')"
  />
</template>
