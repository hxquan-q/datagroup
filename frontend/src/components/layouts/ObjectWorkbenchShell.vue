<script setup lang="ts">
import ListPageShell from "~/components/common/ListPageShell.vue";

defineProps<{
  /** The object catalog was loaded with at least one item. */
  filled: boolean;
  busy: boolean;
}>();

defineSlots<{
  heading(): unknown;
  state(): unknown;
  picker(): unknown;
  default(): unknown;
  fallback?(): unknown;
  overlays?(): unknown;
}>();
</script>

<template>
  <ListPageShell
    class="workbench-page"
    data-object-workbench
    :data-workbench-filled="filled ? '' : undefined"
  >
    <template #heading><slot name="heading" /></template>

    <el-container
      v-loading="busy"
      direction="vertical"
      class="workbench"
      :aria-busy="busy || undefined"
    >
      <el-container v-if="filled" direction="horizontal" class="workbench-grid">
        <el-aside
          role="presentation"
          width="var(--workbench-tree-width)"
          class="workbench-rail"
          data-object-workbench-rail
        >
          <slot name="picker" />
        </el-aside>
        <el-container direction="vertical" class="workbench-body" data-object-workbench-body>
          <slot />
          <div v-if="$slots.fallback" class="workbench-fallback">
            <slot name="fallback" />
          </div>
        </el-container>
      </el-container>
      <slot v-else name="state" />
    </el-container>
    <slot name="overlays" />
  </ListPageShell>
</template>

<style scoped>
.workbench-page :deep(.detail-shell-title-row h1) {
  font-size: var(--font-size-page);
  letter-spacing: 0;
}

.workbench-page :deep(.detail-shell-actions) {
  flex-shrink: 0;
}

.workbench {
  min-inline-size: 0;
  min-block-size: 0;
  flex: none;
  overflow: clip;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-panel);
  background: var(--surface-default);
  box-shadow: var(--shadow-card);
}

.workbench[aria-busy="true"] {
  min-block-size: var(--workbench-row-height);
}

.workbench-grid {
  display: grid;
  min-inline-size: 0;
  min-block-size: 0;
  grid-template-columns: var(--workbench-tree-width) minmax(0, 1fr);
}

.workbench-rail {
  display: grid;
  min-inline-size: 0;
  min-block-size: 0;
  border-inline-end: 1px solid var(--stroke-default);
  overflow: clip;
}

.workbench-body {
  display: grid;
  min-inline-size: 0;
  min-block-size: 0;
  grid-template-columns: minmax(0, 1fr);
}

@media (width >= 768px) {
  .workbench-page[data-workbench-filled] {
    block-size: 100%;
    min-block-size: 0;
  }

  .workbench-page[data-workbench-filled] > .workbench {
    flex: 1 1 0;
  }

  .workbench-grid,
  .workbench-body,
  .workbench-rail {
    grid-template-rows: minmax(0, 1fr);
  }

  .workbench-rail {
    background: var(--surface-subtle);
  }

  /* The feature supplies the two data scroll areas (e.g. a virtualized picker and a table).
     This temporary state is the only scroll owner on the detail side while there is no table. */
  .workbench-fallback {
    overflow: auto;
    overscroll-behavior: contain;
  }
}

@media (width < 768px) {
  .workbench-page :deep(.detail-shell-actions .ep-button--primary) {
    min-block-size: var(--list-row-height);
  }

  .workbench-grid {
    grid-template-columns: minmax(0, 1fr);
  }

  .workbench-rail {
    width: 100%;
    border-inline-end: 0;
    border-block-end: 1px solid var(--stroke-default);
  }
}
</style>
