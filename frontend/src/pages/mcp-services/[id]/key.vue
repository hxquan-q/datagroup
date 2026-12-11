<script setup lang="ts">
import type { McpServiceVO } from "~/api/mcp-service";
import McpAccessGate from "~/components/mcp-service/McpAccessGate.vue";
import McpServiceKeyPanel from "~/components/mcp-service/McpServiceKeyPanel.vue";
import type { ToolDraftAccess } from "~/components/mcp-service/tool-draft-access";

defineOptions({ inheritAttrs: false });
defineProps<{ serviceId: string; service: McpServiceVO | null; draftAccess: ToolDraftAccess }>();
</script>

<template>
  <WorkSurface fill-available density="compact">
    <McpAccessGate v-slot="{ access }" :service-id="serviceId" :draft-access="draftAccess">
      <McpServiceKeyPanel :service-id="serviceId" :code="service?.code ?? ''" :access="access" />
    </McpAccessGate>
  </WorkSurface>
</template>
