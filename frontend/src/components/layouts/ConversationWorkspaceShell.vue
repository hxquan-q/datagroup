<script setup lang="ts">
defineProps<{
  historyOpen: boolean;
  previewOpen: boolean;
}>();

defineSlots<{
  history(): unknown;
  default(): unknown;
  preview?(): unknown;
  overlays?(): unknown;
}>();
</script>

<template>
  <el-container
    direction="horizontal"
    class="conversation-workspace"
    :class="{ 'with-history': historyOpen, 'with-preview': previewOpen }"
    data-conversation-workspace
  >
    <slot name="history" />
    <slot />
    <slot name="preview" />
    <slot name="overlays" />
  </el-container>
</template>

<style scoped>
.conversation-workspace {
  position: relative;
  display: grid;
  min-inline-size: 0;
  min-block-size: 0;
  block-size: 100%;
  grid-template-columns: minmax(0, 1fr);
  grid-template-rows: minmax(0, 1fr);
  /* The transcript and its chrome live in a bounded reading surface. Descendant
     overflow must not turn the outer AppShell landmark into another scroll pane. */
  overflow: clip;
  background: var(--surface-canvas);
}

@media (width > 960px) {
  .conversation-workspace.with-history {
    grid-template-columns: 260px minmax(0, 1fr);
  }
}

@media (width >= 1280px) {
  .conversation-workspace.with-preview {
    grid-template-columns: minmax(0, 1fr) minmax(20rem, min(34vw, 38rem));
  }

  .conversation-workspace.with-history.with-preview {
    grid-template-columns: 260px minmax(0, 1fr) minmax(20rem, min(34vw, 38rem));
  }
}
</style>
