<script setup lang="ts">
import TableRelationList from "~/components/subject/TableRelationList.vue";

defineOptions({ inheritAttrs: false });
defineProps<{ subjectId: string; datasourceId?: string }>();
</script>

<template>
  <TableRelationList v-if="datasourceId" :subject-id="subjectId" :datasource-id="datasourceId" />
</template>
