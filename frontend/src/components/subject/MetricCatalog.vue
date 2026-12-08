<script setup lang="ts">
import { useId } from "vue";
import { useI18n } from "vue-i18n";
import { ArrowDown, Plus, Search, Upload, X } from "@lucide/vue";
import { Button } from "~/components/ui/button";
import { Input } from "~/components/ui/input";
import { Skeleton } from "~/components/ui/skeleton";
import type { MetricVO } from "~/api/metric";

const props = defineProps<{
  items: MetricVO[];
  selected?: string;
  canJump: boolean;
  pending: boolean;
  failed: boolean;
  q: string;
  page: number;
  size: number;
  total: number;
}>();
const emit = defineEmits<{
  search: [q: string];
  page: [value: number];
  select: [id: string];
  create: [];
  importDbt: [];
  jump: [];
  retry: [];
}>();
const keyword = defineModel<string>("keyword", { required: true });
const { t } = useI18n();
const heading = useId();
const searchId = useId();

function clear() {
  keyword.value = "";
  if (props.q) emit("search", "");
}
</script>

<template>
  <WorkSurface as="section" class="metric-catalog" :aria-labelledby="heading">
    <div class="flex min-w-0 flex-wrap items-start justify-between gap-2">
      <div>
        <h2 :id="heading" class="catalog-title">{{ t("subjectWorkspace.metrics.listLabel") }}</h2>
        <p v-if="!failed && !pending" class="catalog-count" aria-live="polite">
          {{ t("subjectWorkspace.metrics.resultCount", { count: total }) }}
        </p>
      </div>
      <Button
        type="button"
        variant="outline"
        size="sm"
        class="catalog-create"
        @click="emit('create')"
      >
        <Plus :size="15" :stroke-width="1.75" aria-hidden="true" />
        {{ t("metric.createButton") }}
      </Button>
    </div>
    <form class="catalog-search" role="search" @submit.prevent="emit('search', keyword)">
      <label :for="searchId" class="sr-only">{{ t("metric.searchPlaceholder") }}</label>
      <Input
        :id="searchId"
        v-model="keyword"
        type="search"
        class="min-w-0 flex-1"
        :placeholder="t('metric.searchPlaceholder')"
      />
      <Button
        v-if="keyword || q"
        type="button"
        size="icon-sm"
        variant="ghost"
        :aria-label="t('subjectWorkspace.metrics.clearFilter')"
        @click="clear"
      >
        <X :size="15" :stroke-width="1.75" aria-hidden="true" />
      </Button>
      <Button type="submit" size="icon-sm" variant="outline" :aria-label="t('common.search')">
        <Search :size="15" :stroke-width="1.75" aria-hidden="true" />
      </Button>
    </form>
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
        @click="emit('select', item.id)"
      >
        <span class="catalog-name" :title="item.name">{{ item.name }}</span>
        <span class="catalog-code" :title="item.code">{{ item.code }}</span>
      </button>
    </nav>
    <div v-else class="catalog-status" role="status">
      <p>{{ q ? t("subjectWorkspace.noMatches") : t("metric.emptyList") }}</p>
      <Button v-if="q" type="button" variant="outline" size="sm" @click="clear">{{
        t("subjectWorkspace.metrics.clearFilter")
      }}</Button>
    </div>

    <el-pagination
      v-if="!failed && !pending && (total > size || page > 1)"
      :current-page="page"
      :page-size="size"
      :total="total"
      layout="prev, pager, next"
      size="small"
      :pager-count="3"
      class="justify-center"
      @update:current-page="emit('page', $event)"
    />
    <div class="catalog-footer">
      <Button type="button" variant="ghost" size="sm" @click="emit('importDbt')">
        <Upload :size="15" :stroke-width="1.75" aria-hidden="true" />
        {{ t("subjectWorkspace.metrics.dbtImport") }}
      </Button>
      <Button
        v-if="canJump"
        type="button"
        variant="ghost"
        size="sm"
        class="catalog-jump"
        @click="emit('jump')"
      >
        {{ t("subjectWorkspace.metrics.jumpToDetail") }}
        <ArrowDown :size="15" :stroke-width="1.75" aria-hidden="true" />
      </Button>
    </div>
  </WorkSurface>
</template>

<style scoped>
.metric-catalog {
  gap: 12px;
  padding: 16px;
}
.catalog-title {
  color: var(--ink-primary);
  font-size: var(--font-size-section);
  font-weight: 600;
  line-height: 1.35;
}
.catalog-count,
.catalog-status {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}
.catalog-count {
  margin-top: 2px;
}
.catalog-status {
  display: grid;
  justify-items: start;
  gap: 8px;
  padding: 12px 0;
}
.catalog-search {
  display: flex;
  align-items: center;
  gap: 4px;
}
.catalog-items {
  display: grid;
  align-content: start;
  gap: 2px;
  max-height: 310px;
  overflow-y: auto;
}
.catalog-item {
  display: grid;
  min-width: 0;
  gap: 2px;
  padding: 8px 12px;
  border-radius: var(--radius-control);
  color: var(--ink-primary);
  text-align: start;
  cursor: pointer;
}
.catalog-item:hover {
  background: var(--surface-subtle);
}
.catalog-item[aria-current="true"] {
  background: var(--brand-soft);
  font-weight: 600;
}
.catalog-item:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: -2px;
}
.catalog-name,
.catalog-code {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.catalog-name {
  font-size: var(--font-size-body);
}
.catalog-code {
  color: var(--ink-secondary);
  font-family: var(--font-mono);
  font-size: var(--font-size-support);
  font-weight: 400;
}
.catalog-footer {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px;
  padding-top: 8px;
  border-top: 1px solid var(--stroke-default);
}
@media (width < 768px) {
  .catalog-items {
    max-height: 160px;
  }
  .catalog-footer :deep(button),
  .catalog-create,
  .catalog-search :deep(button) {
    min-height: 40px;
  }
  .catalog-search :deep(button) {
    min-width: 40px;
  }
}
</style>
