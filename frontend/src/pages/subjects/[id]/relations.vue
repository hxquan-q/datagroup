<route lang="yaml">
meta:
  admin: true
</route>

<script setup lang="ts">
import TableRelationList from "~/components/subject/TableRelationList.vue";

defineOptions({ inheritAttrs: false });
defineProps<{ subjectId: string; datasourceId?: string }>();
defineEmits<{ refresh: [] }>();
</script>

<template>
  <TableRelationList
    v-if="datasourceId"
    :key="subjectId"
    :subject-id="subjectId"
    :datasource-id="datasourceId"
    @refresh="$emit('refresh')"
  />
</template>
