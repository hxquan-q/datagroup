<route lang="yaml">
meta:
  admin: true
</route>

<script setup lang="ts">
import PromptsTab from "~/components/mcp-service/PromptsTab.vue";
import type { ToolDraftAccess } from "~/components/mcp-service/tool-draft-access";

defineOptions({ inheritAttrs: false });
defineProps<{ serviceId: string; draftAccess: ToolDraftAccess }>();
defineEmits<{ refresh: [] }>();
</script>

<template>
  <PromptsTab :service-id="serviceId" :draft-access="draftAccess" @refresh="$emit('refresh')" />
</template>
