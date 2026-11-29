<script setup lang="ts">
import UsageStatsTab from "~/components/mcp-service/UsageStatsTab.vue";

defineOptions({ inheritAttrs: false });
defineProps<{ serviceId: string }>();
</script>

<template>
  <UsageStatsTab :service-id="serviceId" />
</template>
