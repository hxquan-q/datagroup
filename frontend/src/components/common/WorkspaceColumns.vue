<script setup lang="ts">
/**
 * The single source of column templates for multi-column workspaces.
 *
 * A page passes its tracks and never writes `grid-template-columns` itself, so every
 * workspace shares one set of breakpoints and one row behaviour. Columns fill the row
 * height so side-by-side panels share one bottom edge; a column that stacks several panels
 * decides itself how its rows use the extra height.
 *
 * A child spans columns with `data-span`:
 * - `full` covers every column;
 * - `rest` starts at the second column and runs to the end;
 * - `second` moves to the second column once the layout collapses.
 */
const props = withDefaults(
  defineProps<{
    /** Wide-state tracks, e.g. `['minmax(0, 2fr)', 'minmax(0, 1fr)']`. */
    columns: string[];
    /** Container width under which `stacked` replaces `columns`. */
    collapse?: 640 | 680 | 900 | 1024 | 1040;
    /** Tracks below `collapse`; a single column by default. */
    stacked?: string[];
    /** Gap between columns. */
    gap?: "16" | "24";
    /** Stretch the panels to the available workspace height. */
    fillAvailable?: boolean;
  }>(),
  { collapse: 1024, stacked: () => ["minmax(0, 1fr)"], gap: "24" },
);

const tracks = (list: string[]) => list.join(" ");
</script>

<template>
  <div
    class="workspace-columns"
    :class="{ 'workspace-columns--fill': fillAvailable }"
    :data-collapse="props.collapse"
    :style="{
      '--workspace-columns': tracks(props.columns),
      '--workspace-columns-stacked': tracks(props.stacked),
      '--workspace-columns-gap': `${props.gap}px`,
    }"
  >
    <div class="workspace-columns-grid">
      <slot />
    </div>
  </div>
</template>

<style scoped>
/* The queried element is the inner grid, so the container and the grid stay separate. */
.workspace-columns {
  min-width: 0;
  container-type: inline-size;
}

.workspace-columns-grid {
  display: grid;
  min-width: 0;
  align-items: stretch;
  gap: var(--workspace-columns-gap);
  grid-template-columns: var(--workspace-columns);
}

@media (width >= 768px) {
  .workspace-columns--fill {
    display: flex;
    flex: 1 0 auto;
    flex-direction: column;
  }

  .workspace-columns--fill > .workspace-columns-grid {
    flex: 1 0 auto;
  }

  [data-section-bounded-content] .workspace-columns--fill,
  [data-section-bounded-content] .workspace-columns--fill > .workspace-columns-grid {
    flex: 1 1 0;
    min-block-size: 0;
    grid-template-rows: minmax(0, 1fr);
  }
}

.workspace-columns-grid > :deep([data-span="full"]) {
  grid-column: 1 / -1;
}

.workspace-columns-grid > :deep([data-span="rest"]) {
  grid-column: 2 / -1;
}

/* Every supported width is a static container query: a query condition cannot read a custom
   property. `second` keeps a child in the second track once the layout collapses. */
@container (width < 1040px) {
  .workspace-columns[data-collapse="1040"] .workspace-columns-grid {
    grid-template-columns: var(--workspace-columns-stacked);
  }

  .workspace-columns[data-collapse="1040"] .workspace-columns-grid > :deep([data-span="second"]) {
    grid-column: 2;
  }
}

@container (width < 1024px) {
  .workspace-columns[data-collapse="1024"] .workspace-columns-grid {
    grid-template-columns: var(--workspace-columns-stacked);
  }

  .workspace-columns[data-collapse="1024"] .workspace-columns-grid > :deep([data-span="second"]) {
    grid-column: 2;
  }
}

@container (width < 900px) {
  .workspace-columns[data-collapse="900"] .workspace-columns-grid {
    grid-template-columns: var(--workspace-columns-stacked);
  }

  .workspace-columns[data-collapse="900"] .workspace-columns-grid > :deep([data-span="second"]) {
    grid-column: 2;
  }
}

@container (width < 680px) {
  .workspace-columns[data-collapse="680"] .workspace-columns-grid {
    grid-template-columns: var(--workspace-columns-stacked);
  }

  .workspace-columns[data-collapse="680"] .workspace-columns-grid > :deep([data-span="second"]) {
    grid-column: 2;
  }
}

@container (width < 640px) {
  .workspace-columns[data-collapse="640"] .workspace-columns-grid {
    grid-template-columns: var(--workspace-columns-stacked);
  }

  .workspace-columns[data-collapse="640"] .workspace-columns-grid > :deep([data-span="second"]) {
    grid-column: 2;
  }
}

/* One column has no second track, so every span falls back to normal flow. */
@container (width < 640px) {
  .workspace-columns[data-collapse] .workspace-columns-grid {
    grid-template-columns: minmax(0, 1fr);
  }

  .workspace-columns[data-collapse] .workspace-columns-grid > :deep([data-span]) {
    grid-column: auto;
  }
}
</style>
