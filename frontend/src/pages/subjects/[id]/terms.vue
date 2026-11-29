<script setup lang="ts">
import TermManager from "~/components/subject/TermManager.vue";

defineOptions({ inheritAttrs: false });
defineProps<{ subjectId: string; datasourceId?: string }>();
</script>

<template>
  <TermManager :subject-id="subjectId" />
</template>
