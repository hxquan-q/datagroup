<script setup lang="ts">
import { useI18n } from "vue-i18n";
import { Button } from "~/components/ui/button";
import { Skeleton } from "~/components/ui/skeleton";
import type { MetricVO } from "~/api/metric";

defineProps<{
  items: MetricVO[];
  selected?: string;
  pending: boolean;
  failed: boolean;
  q: string;
}>();
const emit = defineEmits<{ select: [id: string]; clear: []; retry: [] }>();
const { t } = useI18n();

function selectItem(event: MouseEvent, id: string) {
  // A pointer selection should be the restore target even on browsers that don't focus buttons on click.
  if (event.currentTarget instanceof HTMLElement)
    event.currentTarget.focus({ preventScroll: true });
  emit("select", id);
}
</script>

<template>
  <div v-if="failed" class="catalog-status" role="status">
    <p>{{ t("subjectWorkspace.metrics.catalogFailed") }}</p>
    <Button type="button" variant="outline" size="sm" @click="emit('retry')">{{
      t("subjectWorkspace.metrics.retry")
    }}</Button>
  </div>
  <div
    v-else-if="pending"
    class="grid gap-2"
    aria-busy="true"
    role="status"
    :aria-label="t('subjectWorkspace.metrics.loadingCatalog')"
  >
    <Skeleton v-for="index in 3" :key="index" class="h-10" />
  </div>
  <nav
    v-else-if="items.length"
    class="catalog-items"
    :aria-label="t('subjectWorkspace.metrics.listLabel')"
  >
    <button
      v-for="item in items"
      :key="item.id"
      type="button"
      :aria-current="item.id === selected ? 'true' : undefined"
      class="catalog-item"
      @click="selectItem($event, item.id)"
    >
      <span class="catalog-name" :title="item.name">{{ item.name }}</span>
      <span class="catalog-code" :title="item.code">{{ item.code }}</span>
    </button>
  </nav>
  <div v-else class="catalog-status" role="status">
    <p>{{ q ? t("subjectWorkspace.noMatches") : t("metric.emptyList") }}</p>
    <Button v-if="q" type="button" variant="outline" size="sm" @click="emit('clear')">{{
      t("subjectWorkspace.metrics.clearFilter")
    }}</Button>
  </div>
</template>

<style scoped>
.catalog-status {
  display: grid;
  justify-items: start;
  gap: 8px;
  padding: 12px;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}

.catalog-items {
  display: grid;
  align-content: start;
  padding-block: 4px;
}

.catalog-item {
  display: grid;
  min-width: 0;
  gap: 2px;
  padding: 8px 12px;
  border-bottom: 1px solid var(--stroke-default);
  color: var(--ink-primary);
  text-align: start;
  cursor: pointer;
}

.catalog-item:last-child {
  border-bottom: 0;
}

.catalog-item:hover {
  background: var(--surface-subtle);
}

.catalog-item[aria-current="true"] {
  background: var(--brand-soft);
  color: var(--brand-link);
  font-weight: 600;
}

.catalog-item:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: -2px;
}

.catalog-code {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.catalog-name {
  overflow-wrap: anywhere;
  font-size: var(--font-size-body);
}

.catalog-code {
  color: var(--ink-secondary);
  font-family: var(--font-mono);
  font-size: var(--font-size-support);
  font-weight: 400;
}
</style>
