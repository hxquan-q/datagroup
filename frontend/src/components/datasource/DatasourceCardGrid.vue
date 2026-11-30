<script setup lang="ts">
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import { ArrowUpRight, Database } from "@lucide/vue";
import type { DatasourceVO } from "~/api/datasource";

const props = defineProps<{
  datasources: DatasourceVO[];
  hasFilter?: boolean;
}>();

const emit = defineEmits<{
  tableManage: [datasource: DatasourceVO];
}>();

const { t } = useI18n();

const emptyDescription = computed(() =>
  props.hasFilter ? t("common.noSearchResults") : t("datasource.emptyList"),
);

function metaText(datasource: DatasourceVO): string {
  const parts = [datasource.type];
  if (datasource.default_schema) {
    parts.push(datasource.default_schema);
  }
  return parts.join(" · ");
}
</script>

<template>
  <div v-if="datasources.length === 0" class="card-empty">
    <el-empty :description="emptyDescription" />
  </div>
  <div v-else class="resource-card-grid">
    <article
      v-for="datasource in datasources"
      :key="datasource.id"
      class="resource-card"
      role="button"
      tabindex="0"
      @click="emit('tableManage', datasource)"
      @keydown.enter="emit('tableManage', datasource)"
      @keydown.space.prevent="emit('tableManage', datasource)"
    >
      <div class="card-topline">
        <span class="card-icon"><Database :size="20" /></span>
        <span class="card-arrow" aria-hidden="true"><ArrowUpRight :size="17" /></span>
      </div>

      <div class="card-stat-row">
        <div class="card-count">{{ datasource.table_count ?? 0 }}</div>
        <span class="card-unit">{{ t("common.tableUnit") }}</span>
      </div>

      <h3 class="card-name" :title="datasource.name">{{ datasource.name }}</h3>
      <p class="card-desc">
        <span class="card-endpoint font-mono" :title="datasource.jdbc_url">{{
          datasource.jdbc_url
        }}</span>
        <span class="card-meta" :title="metaText(datasource)">{{ metaText(datasource) }}</span>
      </p>
    </article>
  </div>
</template>

<style scoped>
.resource-card-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 18px;
}

.resource-card {
  position: relative;
  min-height: 188px;
  padding: 20px;
  border: 1px solid var(--ep-border-color-lighter);
  border-radius: 24px;
  background: color-mix(in srgb, var(--ep-bg-color) 90%, transparent);
  box-shadow: 0 14px 40px rgba(15, 23, 42, 0.05);
  cursor: pointer;
  transition:
    transform var(--xiaoai-motion),
    border-color var(--xiaoai-motion),
    box-shadow var(--xiaoai-motion);
}

.resource-card:hover {
  transform: translateY(-3px);
  border-color: rgba(37, 99, 235, 0.32);
  box-shadow: 0 22px 52px rgba(37, 99, 235, 0.11);
}

.resource-card:focus-visible {
  outline: 2px solid var(--ep-color-primary);
  outline-offset: 3px;
}

.card-topline {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.card-icon {
  display: grid;
  place-items: center;
  width: 42px;
  height: 42px;
  border-radius: 12px;
  background: linear-gradient(135deg, rgba(37, 99, 235, 0.12), rgba(6, 182, 212, 0.1));
  color: var(--ep-color-primary);
}

.card-arrow {
  display: grid;
  place-items: center;
  padding: 4px;
  border-radius: 8px;
  color: var(--ep-text-color-placeholder);
  transition:
    transform var(--xiaoai-motion),
    color var(--xiaoai-motion);
}

.resource-card:hover .card-arrow {
  color: var(--ep-color-primary);
  transform: translate(2px, -2px);
}

.card-stat-row {
  display: flex;
  align-items: baseline;
  gap: 6px;
  margin-top: 16px;
}

.card-count {
  color: var(--ep-text-color-primary);
  font-size: 32px;
  font-weight: 760;
  letter-spacing: -0.04em;
  line-height: 1;
}

.card-unit {
  color: var(--ep-text-color-placeholder);
  font-size: 12px;
}

.card-name {
  margin: 8px 0 0;
  overflow: hidden;
  color: var(--ep-text-color-secondary);
  font-size: 13px;
  font-weight: 650;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.card-desc {
  margin: 10px 0 12px;
  color: var(--ep-text-color-regular);
  font-size: 13px;
  line-height: 1.65;
}

.card-endpoint {
  display: block;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.card-meta {
  display: block;
  margin-top: 2px;
  overflow: hidden;
  color: var(--ep-text-color-placeholder);
  font-size: 12px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.card-empty {
  padding: 32px 0;
}

@media (width < 1100px) {
  .resource-card-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (width < 768px) {
  .resource-card-grid {
    grid-template-columns: 1fr;
  }
}
</style>
