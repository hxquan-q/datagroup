<script setup lang="ts">
import ValidationCaseList from "~/components/subject/ValidationCaseList.vue";

defineOptions({ inheritAttrs: false });
defineProps<{ subjectId: string; datasourceId?: string }>();
</script>

<template>
  <ValidationCaseList :subject-id="subjectId" />
</template>
