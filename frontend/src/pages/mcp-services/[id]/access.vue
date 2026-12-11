<script setup lang="ts">
import McpAccessGate from "~/components/mcp-service/McpAccessGate.vue";
import McpAccessPolicyForm from "~/components/mcp-service/McpAccessPolicyForm.vue";
import type { ToolDraftAccess } from "~/components/mcp-service/tool-draft-access";

defineOptions({ inheritAttrs: false });
defineProps<{ serviceId: string; draftAccess: ToolDraftAccess }>();
</script>

<template>
  <WorkSurface fill-available density="compact">
    <McpAccessGate v-slot="{ access }" :service-id="serviceId" :draft-access="draftAccess">
      <McpAccessPolicyForm :service-id="serviceId" :access="access" />
    </McpAccessGate>
  </WorkSurface>
</template>
