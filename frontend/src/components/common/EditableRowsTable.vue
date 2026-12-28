<script setup lang="ts" generic="T">
import { Button } from "~/components/ui/button";
import { computed, useTemplateRef } from "vue";
import { useI18n } from "vue-i18n";
import { Trash2 } from "@lucide/vue";

export interface EditableRowsColumn {
  key: string;
  label: string;
  /** CSS grid track, defaults to an equal share of the free width. */
  width?: string;
  center?: boolean;
}

/**
 * Inline-editable rows on a shared grid, so header and inputs keep one column line.
 * Each column renders through the slot named after its key.
 */
const props = defineProps<{
  rows: T[];
  columns: EditableRowsColumn[];
  emptyText?: string;
}>();
const emit = defineEmits<{ remove: [index: number] }>();
defineSlots<Record<string, (scope: { row: T; index: number }) => unknown>>();

const { t } = useI18n();
const table = useTemplateRef<HTMLElement>("table");
function focusLastRow() {
  table.value?.querySelector<HTMLInputElement>(".rows-line:last-child input")?.focus();
}
defineExpose({ focusLastRow });
const template = computed(
  () => `${props.columns.map((column) => column.width || "minmax(0, 1fr)").join(" ")} 40px`,
);
</script>

<template>
  <div ref="table" class="rows-table" :style="{ '--rows-template': template }">
    <div class="rows-line rows-head" aria-hidden="true">
      <span v-for="column in columns" :key="column.key" :class="{ center: column.center }">
        {{ column.label }}
      </span>
      <span />
    </div>
    <div v-for="(row, index) in rows" :key="index" class="rows-line">
      <div
        v-for="column in columns"
        :key="column.key"
        class="rows-cell"
        :class="{ center: column.center }"
      >
        <span class="rows-mobile-label" aria-hidden="true">{{ column.label }}</span>
        <slot :name="column.key" :row="row" :index="index" />
      </div>
      <Button
        type="button"
        variant="link-destructive"
        size="icon"
        :aria-label="t('common.delete')"
        @click="emit('remove', index)"
        ><Trash2 aria-hidden="true"
      /></Button>
    </div>
    <p v-if="!rows.length && emptyText" class="rows-empty">{{ emptyText }}</p>
  </div>
</template>

<style scoped>
.rows-table {
  border-top: 1px solid var(--stroke-default);
}

.rows-line {
  display: grid;
  grid-template-columns: var(--rows-template);
  align-items: center;
  gap: 12px;
  min-height: 48px;
  border-bottom: 1px solid var(--stroke-default);
}

.rows-head {
  min-height: 40px;
  color: var(--ep-text-color-secondary);
  font-size: var(--font-size-support);
  font-weight: 500;
}

.rows-cell {
  min-width: 0;
}

.center {
  display: flex;
  justify-content: center;
}

.rows-empty {
  margin: 0;
  padding: 16px 0;
  color: var(--ep-text-color-secondary);
  border-bottom: 1px solid var(--stroke-default);
}

.rows-mobile-label {
  display: none;
}

@media (width < 768px) {
  .rows-cell {
    display: grid;
    justify-content: stretch;
    gap: 4px;
  }

  .rows-mobile-label {
    display: block;
    color: var(--ink-secondary);
    font-size: var(--font-size-support);
  }
  .rows-line {
    grid-template-columns: minmax(0, 1fr);
    gap: 8px;
    padding: 8px 0;
  }

  .rows-head {
    display: none;
  }
}
</style>
