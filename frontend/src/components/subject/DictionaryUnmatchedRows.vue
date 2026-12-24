<script setup lang="ts">
import { useI18n } from "vue-i18n";
import { CircleAlert } from "@lucide/vue";
import type { UnmatchedDictionaryRow } from "~/api/assistant";

defineProps<{ rows: UnmatchedDictionaryRow[] }>();
const { t } = useI18n();
</script>

<template>
  <section v-if="rows.length" class="unmatched-rows" role="status">
    <h3 class="unmatched-title">
      <CircleAlert :size="16" :stroke-width="1.75" aria-hidden="true" />
      {{ t("assistant.unmatched.title", { count: rows.length }) }}
    </h3>
    <!-- Focusable so the keyboard can scroll a long list. -->
    <ul class="unmatched-list" tabindex="0" :aria-label="t('assistant.unmatched.list')">
      <li v-for="row in rows" :key="`${row.sheet}-${row.row_number}`" class="unmatched-row">
        <span class="unmatched-position">{{
          t("assistant.unmatched.position", { sheet: row.sheet, row: row.row_number })
        }}</span>
        <span class="unmatched-name">{{
          [row.table_name, row.column_name].filter(Boolean).join(".")
        }}</span>
        <span>{{ t(`assistant.unmatched.reasons.${row.reason}`) }}</span>
      </li>
    </ul>
  </section>
</template>

<style scoped>
.unmatched-rows {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 8px;
  padding: 10px 12px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
  container-type: inline-size;
}

.unmatched-title {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0;
  color: var(--ink-heading);
  font-size: var(--font-size-body);
  font-weight: 600;
  line-height: 1.4;
}

.unmatched-title > svg {
  flex: none;
  color: var(--status-warning);
}

.unmatched-list {
  display: flex;
  max-height: 200px;
  flex-direction: column;
  gap: 4px;
  margin: 0;
  padding: 0 0 0 24px;
  overflow-y: auto;
  color: var(--ink-primary);
  font-size: var(--font-size-support);
  line-height: 1.5;
  list-style: none;
}

.unmatched-row {
  display: flex;
  flex-wrap: wrap;
  gap: 0 16px;
}

.unmatched-position {
  color: var(--ink-secondary);
  font-variant-numeric: tabular-nums;
}

.unmatched-name {
  min-width: 0;
  font-family: var(--font-mono);
  overflow-wrap: anywhere;
}

@container (width >= 560px) {
  .unmatched-list {
    display: grid;
    grid-template-columns: max-content minmax(0, max-content) minmax(12em, 1fr);
    column-gap: 16px;
  }

  .unmatched-row {
    display: grid;
    grid-column: 1 / -1;
    grid-template-columns: subgrid;
  }
}
</style>
