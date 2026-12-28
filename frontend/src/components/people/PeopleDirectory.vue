<script setup lang="ts">
import { useElementSize } from "@vueuse/core";
import { useTemplateRef } from "vue";
import WorkspaceColumns from "~/components/common/WorkspaceColumns.vue";

defineProps<{ label: string }>();

const collapseAt = 900;
const container = useTemplateRef<HTMLElement>("container");
const { width } = useElementSize(container);
</script>

<template>
  <div ref="container" class="section-catalog min-w-0">
    <WorkspaceColumns
      :columns="['minmax(0, 1fr)', 'minmax(300px, 360px)']"
      :collapse="collapseAt"
      fill-available
      gap="16"
    >
      <slot :viewport-label="width >= collapseAt ? label : undefined" />
    </WorkspaceColumns>
  </div>
</template>

<style scoped>
[data-section-bounded-content] .section-catalog :deep(:is(.people-list-panel, .people-detail)) {
  min-block-size: 0;
}

[data-section-bounded-content] .section-catalog :deep(.people-detail) {
  overflow: auto;
}
</style>
