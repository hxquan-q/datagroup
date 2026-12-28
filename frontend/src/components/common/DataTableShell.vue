<script setup lang="ts">
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "~/components/ui/select";
import { useMediaQuery, useWindowSize } from "@vueuse/core";
import { computed, inject, ref, watch } from "vue";
import { useI18n } from "vue-i18n";

import DataCardsSkeleton from "./DataCardsSkeleton.vue";
import DataTableSkeleton from "./DataTableSkeleton.vue";
import { claimSectionWorkspaceBodies } from "./sectionWorkspaceBodies";

const { t } = useI18n();
const { width } = useWindowSize();

interface Props {
  loading?: boolean;
  total?: number;
  page?: number;
  pageSize?: number;
  pageSizes?: number[];
  compact?: boolean;
  frameless?: boolean;
  catalog?: boolean;
  /** Scroll rows inside the shell's own height with a sticky header, without claiming workspace height. */
  fixedBody?: boolean;
  paginationDisabled?: boolean;
  showRange?: boolean;
  /** Accessible name for the directory body in a fill-available ListPageShell. */
  viewportLabel?: string;
  /** The route's applied list query, never unsubmitted text typed in a filter. */
  viewportKey?: string;
  /** Render the built-in skeleton body instead of the default slot while the list has no rows to show. */
  skeleton?: boolean;
  /** Accessible name for the skeleton status region. */
  skeletonLabel?: string;
  /** Skeleton body shape matching the active collection view. */
  skeletonVariant?: "table" | "cards";
}

const props = withDefaults(defineProps<Props>(), {
  loading: false,
  total: 0,
  page: 1,
  pageSize: 10,
  pageSizes: () => [10, 20, 50, 100],
  compact: false,
  frameless: false,
  catalog: false,
  fixedBody: false,
  paginationDisabled: false,
  showRange: true,
  viewportLabel: undefined,
  viewportKey: undefined,
  skeleton: false,
  skeletonLabel: "",
  skeletonVariant: "table",
});

const viewport = ref<HTMLElement>();
const canFitViewport = useMediaQuery("(min-width: 768px) and (min-height: 30rem)");
const scrollsInPlace = computed(() => Boolean(props.viewportLabel) && canFitViewport.value);

const claimSection = inject(claimSectionWorkspaceBodies, undefined);
watch(
  scrollsInPlace,
  (bounded, _, onCleanup) => {
    const release = bounded ? claimSection?.() : undefined;
    if (release) onCleanup(release);
  },
  { immediate: true },
);

watch(
  [() => props.viewportKey, () => props.page, () => props.pageSize],
  () => {
    if ((props.fixedBody || scrollsInPlace.value) && viewport.value) viewport.value.scrollTop = 0;
  },
  { flush: "post" },
);

const first = computed(() => Math.min(props.total, (props.page - 1) * props.pageSize + 1));
const last = computed(() => Math.min(props.total, props.page * props.pageSize));
const paginationLayout = computed(() =>
  props.pageSizes.length > 1 ? "slot, prev, pager, next" : "prev, pager, next",
);

const emit = defineEmits<{
  (e: "pageChange", page: number): void;
  (e: "pageSizeChange", size: number): void;
}>();
</script>

<template>
  <div
    v-loading="props.loading && !props.skeleton"
    class="data-table-shell"
    :class="{
      'data-table-shell--compact': props.compact,
      'data-table-shell--frameless': props.frameless,
      'data-table-shell--catalog': props.catalog,
      'data-table-shell--viewport': props.viewportLabel,
      'data-table-shell--fixed-body': props.fixedBody,
    }"
  >
    <div v-if="$slots.toolbar || $slots.toolbarActions" class="data-table-toolbar">
      <ConsoleToolbar v-if="$slots.toolbarActions">
        <slot name="toolbar" />
        <template #actions>
          <slot name="toolbarActions" />
        </template>
      </ConsoleToolbar>
      <slot v-else name="toolbar" />
    </div>

    <div
      ref="viewport"
      class="data-table-body"
      :data-catalog-content="props.viewportLabel ? '' : undefined"
      :role="scrollsInPlace ? 'region' : undefined"
      :aria-label="scrollsInPlace ? props.viewportLabel : undefined"
      :tabindex="scrollsInPlace ? 0 : undefined"
    >
      <template v-if="props.skeleton">
        <DataCardsSkeleton
          v-if="props.skeletonVariant === 'cards'"
          :label="props.skeletonLabel || t('common.loading')"
        />
        <DataTableSkeleton v-else :label="props.skeletonLabel || t('common.loading')" />
      </template>
      <slot v-else />
    </div>

    <div v-if="total > 0" class="data-table-footer">
      <span v-if="catalog && showRange" class="total-text" aria-live="polite">
        {{ t("common.tableRange", { first, last, total }) }}
      </span>
      <span v-else class="total-text">
        {{ t("common.total", { total }) }}
      </span>
      <el-pagination
        class="data-table-pagination"
        :layout="paginationLayout"
        :pager-count="width < 768 ? 5 : 7"
        :disabled="props.loading || props.paginationDisabled"
        :current-page="page"
        :page-size="pageSize"
        :total="total"
        @current-change="(p: number) => emit('pageChange', p)"
      >
        <span v-if="pageSizes.length > 1" class="ep-pagination__sizes">
          <Select
            :model-value="pageSize"
            :disabled="props.loading || props.paginationDisabled"
            @update:model-value="(size) => emit('pageSizeChange', Number(size))"
          >
            <SelectTrigger class="w-32" :aria-label="t('common.rowsPerPage')"
              ><SelectValue
            /></SelectTrigger>
            <SelectContent
              ><SelectItem v-for="size in pageSizes" :key="size" :value="size">{{
                t("common.pageSizeOption", { size })
              }}</SelectItem></SelectContent
            >
          </Select>
        </span>
      </el-pagination>
    </div>
  </div>
</template>

<style scoped>
.data-table-shell {
  display: flex;
  flex-direction: column;
  flex-grow: 0;
  flex-shrink: 1;
  min-width: 0;
  overflow: clip;
  border: 1px solid var(--xiaoai-surface-border);
  border-radius: var(--xiaoai-surface-radius);
  background: var(--surface-default);
  box-shadow: var(--xiaoai-surface-shadow);
}

.data-table-toolbar {
  padding: 14px 16px;
  border-bottom: 1px solid var(--stroke-default);
  flex-shrink: 0;
}

@media (width >= 768px) {
  .data-table-toolbar {
    padding-block: 6px 5px;
    min-height: var(--toolbar-height);
  }
}

.data-table-body {
  display: flex;
  flex-direction: column;
  flex: 0 0 auto;
  overflow: visible;
}

.data-table-body :deep(.el-table),
.data-table-body :deep(.ep-table) {
  height: auto;
}

.data-table-shell--compact {
  display: block;
  flex: initial;
}

.data-table-shell--compact .data-table-body {
  display: block;
  flex: initial;
  overflow: visible;
}

.data-table-shell--compact .data-table-body :deep(.el-table),
.data-table-shell--compact .data-table-body :deep(.ep-table) {
  height: auto;
}

.data-table-shell--frameless {
  gap: 16px;
  overflow: visible;
  border: none;
  border-radius: 0;
  background: transparent;
  box-shadow: none;
}

.data-table-shell--frameless .data-table-toolbar {
  border: 1px solid var(--xiaoai-surface-border);
  border-radius: var(--xiaoai-surface-radius);
  background: var(--surface-default);
  box-shadow: var(--xiaoai-surface-shadow);
}

.data-table-shell--frameless .data-table-body {
  overflow: visible;
}

.data-table-shell--frameless .data-table-footer {
  border: 1px solid var(--xiaoai-surface-border);
  border-radius: var(--xiaoai-surface-radius);
  background: var(--surface-default);
  box-shadow: var(--xiaoai-surface-shadow);
}

.data-table-footer {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 14px 16px;
  border-top: 1px solid var(--stroke-default);
  flex-shrink: 0;
}

.data-table-pagination {
  --ep-pagination-hover-color: var(--brand-link);

  flex-wrap: wrap;
  max-width: 100%;
}

.data-table-shell--compact .data-table-footer {
  padding: 10px 12px;
}

.total-text {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}

@media (width >= 768px) {
  /* Catalog, workspace and subject sub-tab tables sit on a crisp white card surface lifted off the canvas. */
  :where(.app-main > .table-page) > .data-table-shell--catalog:not(.data-table-shell--frameless),
  :where([data-workspace-shell] .table-page) > .data-table-shell:not(.data-table-shell--frameless),
  :where(.detail-page-content)
    .data-table-shell:not(
      .data-table-shell--compact,
      .data-table-shell--frameless,
      [role="dialog"] *
    ) {
    overflow: clip;
    border: 1px solid var(--stroke-default);
    border-radius: var(--radius-panel);
    background: var(--surface-default);
    box-shadow: var(--shadow-card);

    .data-table-toolbar,
    .data-table-footer {
      border-inline: 0;
      border-radius: 0;
      box-shadow: none;
    }

    .data-table-toolbar {
      padding-inline: 16px;
      border-block-start: 0;
      border-block-end: 1px solid var(--stroke-default);
      background: var(--surface-default);
    }

    .data-table-footer {
      min-height: 40px;
      padding-block: 4px;
      padding-inline: 16px;
      border-block-start: 1px solid var(--stroke-default);
      border-block-end: 0;
      background: var(--surface-default);
    }

    .total-text {
      font-size: var(--font-size-support);
    }

    .data-table-pagination {
      --ep-pagination-bg-color: transparent;
      --ep-pagination-button-disabled-bg-color: transparent;
    }
  }

  /* Frameless shells stay flush without adding a card frame. */
  :where(.table-page) > .data-table-shell--frameless {
    overflow: visible;
    border: 0;
    border-radius: 0;
    background: transparent;
    box-shadow: none;

    .data-table-toolbar,
    .data-table-footer {
      border-inline: 0;
      border-radius: 0;
      box-shadow: none;
    }

    .data-table-toolbar {
      padding-inline: 0;
      border-block-start: 0;
      border-block-end: 1px solid var(--stroke-default);
      background: transparent;
    }

    .data-table-footer {
      min-height: 36px;
      padding-block: 2px 1px;
      padding-inline: 0;
      border-block-start: 1px solid var(--stroke-default);
      border-block-end: 0;
      background: var(--surface-canvas);
    }

    .total-text {
      font-size: var(--font-size-support);
    }

    .data-table-pagination {
      --ep-pagination-bg-color: transparent;
      --ep-pagination-button-disabled-bg-color: transparent;
    }
  }
}

@media (width >= 768px) {
  .data-table-shell--catalog > .data-table-toolbar {
    padding-block: 8px;
  }
}
@media (width < 768px) {
  .data-table-shell--catalog .data-table-footer {
    align-items: center;
    flex-direction: row;
    gap: 6px 12px;
    padding-block: 10px;
  }
  .data-table-shell--catalog
    .data-table-pagination
    :deep(:is(.ep-pagination__sizes, .el-pagination__sizes)) {
    flex: 0 0 auto;
  }
  .data-table-footer {
    align-items: stretch;
    flex-direction: column;
  }

  .data-table-pagination :deep(:is(.ep-pagination__sizes, .el-pagination__sizes)) {
    flex: 0 0 100%;
    margin-inline: 0;
  }
}

@media (width >= 768px) and (height >= 30rem) {
  .data-table-shell--viewport {
    flex: 1 1 0%;
    min-block-size: 0;
  }

  .data-table-shell--fixed-body {
    flex: none;
    min-block-size: 0;
  }

  .data-table-shell--viewport > .data-table-body,
  .data-table-shell--fixed-body > .data-table-body {
    display: block;
    flex: 1 1 0%;
    min-block-size: 0;
    /* The footer is a separate flex item, never a sticky overlay over the rows. */
    overflow: auto;
    overscroll-behavior-block: contain;
    /* Keep keyboard focus targets clear of the sticky header on nearest-scroll. */
    scroll-padding-block-start: 48px;
  }

  :where([data-workspace-shell], .app-main > .table-page)
    :is(.data-table-shell--viewport, .data-table-shell--fixed-body)
    > .data-table-body {
    scrollbar-gutter: stable;
  }

  .data-table-shell--viewport > .data-table-body:focus-visible {
    outline: 2px solid var(--focus-ring);
    outline-offset: -2px;
  }

  /* Keep the header pinned to the scrolling body; overflow: clip lets sticky escape .ep-table. */
  :is(.data-table-shell--viewport, .data-table-shell--fixed-body)
    > .data-table-body
    :deep(:is(.el-table, .ep-table)) {
    overflow: clip;
  }

  :is(.data-table-shell--viewport, .data-table-shell--fixed-body)
    > .data-table-body
    :deep(:is(.el-table__header-wrapper, .ep-table__header-wrapper)) {
    position: sticky;
    top: 0;
    z-index: 10;
    background: var(--surface-subtle);
  }
}
</style>
