<script setup lang="ts">
import MetricList from "~/components/subject/MetricList.vue";

defineOptions({ inheritAttrs: false });
defineProps<{ subjectId: string; datasourceId?: string }>();
</script>

<template>
  <MetricList :subject-id="subjectId" />
</template>
