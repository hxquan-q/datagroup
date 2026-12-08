<script setup lang="ts">
import { useWindowSize } from "@vueuse/core";
import { computed } from "vue";
import { useI18n } from "vue-i18n";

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
  paginationDisabled?: boolean;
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
  paginationDisabled: false,
});

const first = computed(() => Math.min(props.total, (props.page - 1) * props.pageSize + 1));
const last = computed(() => Math.min(props.total, props.page * props.pageSize));
const paginationLayout = computed(() =>
  props.pageSizes.length > 1 ? "sizes, prev, pager, next" : "prev, pager, next",
);

const emit = defineEmits<{
  (e: "pageChange", page: number): void;
  (e: "pageSizeChange", size: number): void;
}>();
</script>

<template>
  <div
    v-loading="props.loading"
    class="data-table-shell"
    :class="{
      'data-table-shell--compact': props.compact,
      'data-table-shell--frameless': props.frameless,
      'data-table-shell--catalog': props.catalog,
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

    <div class="data-table-body">
      <slot />
    </div>

    <div v-if="total > 0" class="data-table-footer">
      <span v-if="catalog" class="total-text" aria-live="polite">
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
        :page-sizes="pageSizes"
        :total="total"
        @current-change="(p: number) => emit('pageChange', p)"
        @size-change="(s: number) => emit('pageSizeChange', s)"
      />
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
  background: var(--ep-bg-color);
  box-shadow: var(--xiaoai-surface-shadow);
}

.data-table-toolbar {
  padding: 14px 16px;
  border-bottom: 1px solid var(--ep-border-color-lighter);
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
  --el-table-border-color: transparent;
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
  background: var(--ep-bg-color);
  box-shadow: var(--xiaoai-surface-shadow);
}

.data-table-shell--frameless .data-table-body {
  overflow: visible;
}

.data-table-shell--frameless .data-table-footer {
  border: 1px solid var(--xiaoai-surface-border);
  border-radius: var(--xiaoai-surface-radius);
  background: var(--ep-bg-color);
  box-shadow: var(--xiaoai-surface-shadow);
}

.data-table-footer {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 14px 16px;
  border-top: 1px solid var(--ep-border-color-lighter);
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
  :where(.table-page) > .data-table-shell,
  :where(.detail-page-content .scope-panel)
    .data-table-shell--compact:not(.ep-dialog *, .ep-drawer *),
  :where(.detail-page-content)
    .data-table-shell:not(.data-table-shell--compact, .ep-dialog *, .ep-drawer *) {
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

    &:not(.data-table-shell--frameless, :has(> .data-table-toolbar)) .data-table-body {
      border-block-start: 1px solid var(--stroke-default);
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
</style>
