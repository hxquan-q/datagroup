<script setup lang="ts">
import ValidationCaseList from "~/components/subject/ValidationCaseList.vue";

defineOptions({ inheritAttrs: false });
defineProps<{ subjectId: string; datasourceId?: string }>();
defineEmits<{ refresh: [] }>();
</script>

<template>
  <ValidationCaseList :key="subjectId" :subject-id="subjectId" @refresh="$emit('refresh')" />
</template>
