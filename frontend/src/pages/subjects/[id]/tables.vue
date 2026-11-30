<script setup lang="ts">
import SubjectTableList from "~/components/subject/SubjectTableList.vue";

defineOptions({ inheritAttrs: false });
defineProps<{ subjectId: string; datasourceId?: string }>();
defineEmits<{ refresh: [] }>();
</script>

<template>
  <SubjectTableList
    v-if="datasourceId"
    :subject-id="subjectId"
    :datasource-id="datasourceId"
    @refresh="$emit('refresh')"
  />
</template>
