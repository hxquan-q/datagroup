<route lang="yaml">
meta:
  admin: true
</route>

<script setup lang="ts">
import DataScopeTab from "~/components/mcp-service/DataScopeTab.vue";

defineOptions({ inheritAttrs: false });
defineProps<{ serviceId: string }>();
defineEmits<{ refresh: [] }>();
</script>

<template>
  <DataScopeTab :service-id="serviceId" @refresh="$emit('refresh')" />
</template>
