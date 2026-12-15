<script setup lang="ts">
import TermManager from "~/components/subject/TermManager.vue";

defineOptions({ inheritAttrs: false });
defineProps<{ subjectId: string; datasourceId?: string }>();
defineEmits<{ refresh: [] }>();
</script>

<template>
  <TermManager :subject-id="subjectId" :datasource-id="datasourceId" @refresh="$emit('refresh')" />
</template>
