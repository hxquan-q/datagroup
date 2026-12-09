<script setup lang="ts">
import SubjectTableList from "~/components/subject/SubjectTableList.vue";

defineOptions({ inheritAttrs: false });
defineProps<{ subjectId: string; datasourceId?: string }>();
</script>

<template>
  <SubjectTableList
    v-if="datasourceId"
    :key="subjectId"
    :subject-id="subjectId"
    :datasource-id="datasourceId"
  />
</template>
