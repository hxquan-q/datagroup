<route lang="yaml">
meta:
  admin: true
</route>

<script setup lang="ts">
import type { McpServiceVO } from "~/api/mcp-service";
import McpAccessGate from "~/components/mcp-service/McpAccessGate.vue";
import McpAccessPolicyForm from "~/components/mcp-service/McpAccessPolicyForm.vue";
import McpServiceKeyPanel from "~/components/mcp-service/McpServiceKeyPanel.vue";
import type { ToolDraftAccess } from "~/components/mcp-service/tool-draft-access";

defineOptions({ inheritAttrs: false });
defineProps<{ serviceId: string; service: McpServiceVO | null; draftAccess: ToolDraftAccess }>();
</script>

<template>
  <WorkSurface fill-available density="compact">
    <McpAccessGate v-slot="{ access }" :service-id="serviceId" :draft-access="draftAccess">
      <div class="grid gap-8">
        <McpServiceKeyPanel :service-id="serviceId" :code="service?.code ?? ''" :access="access" />
        <McpAccessPolicyForm :service-id="serviceId" :access="access" />
      </div>
    </McpAccessGate>
  </WorkSurface>
</template>
