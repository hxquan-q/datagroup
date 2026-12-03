<script setup lang="ts">
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import { ArrowUpRight, Layers } from "@lucide/vue";
import type { SubjectVO } from "~/api/subject";

const props = defineProps<{
  subjects: SubjectVO[];
  hasFilter?: boolean;
}>();

const emit = defineEmits<{
  detail: [subject: SubjectVO];
}>();

const { t } = useI18n();

const emptyDescription = computed(() =>
  props.hasFilter ? t("common.noSearchResults") : t("subject.noSubject"),
);

function primaryDesc(subject: SubjectVO): string {
  return subject.description || subject.datasource_name || "-";
}
</script>

<template>
  <div v-if="subjects.length === 0" class="card-empty">
    <el-empty :description="emptyDescription" />
  </div>
  <div v-else class="resource-card-grid">
    <article
      v-for="subject in subjects"
      :key="subject.id"
      class="resource-card"
      role="button"
      tabindex="0"
      @click="emit('detail', subject)"
      @keydown.enter="emit('detail', subject)"
      @keydown.space.prevent="emit('detail', subject)"
    >
      <div class="card-topline">
        <span class="card-icon"><Layers :size="20" /></span>
        <span class="card-arrow" aria-hidden="true"><ArrowUpRight :size="17" /></span>
      </div>

      <div class="card-stat-row">
        <div class="card-count">{{ subject.table_count ?? 0 }}</div>
        <span class="card-unit">{{ t("common.tableUnit") }}</span>
      </div>

      <h3 class="card-name" :title="subject.name">{{ subject.name }}</h3>
      <p class="card-desc">
        <span class="card-summary" :title="primaryDesc(subject)">{{ primaryDesc(subject) }}</span>
        <span
          v-if="subject.description && subject.datasource_name"
          class="card-meta"
          :title="subject.datasource_name"
        >
          {{ subject.datasource_name }}
        </span>
      </p>
    </article>
  </div>
</template>

<style scoped>
.resource-card-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 24px;
}

.resource-card {
  position: relative;
  min-height: 196px;
  padding: 24px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-card);
  background: var(--surface-default);
  box-shadow: var(--shadow-card);
  cursor: pointer;
  transition:
    transform var(--xiaoai-motion),
    box-shadow var(--xiaoai-motion),
    border-color var(--xiaoai-motion);
}

.resource-card:hover {
  transform: translateY(-4px);
  border-color: var(--stroke-strong);
  box-shadow: var(--shadow-card-hover);
}

.resource-card:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: 3px;
}

.card-topline {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.card-icon {
  display: grid;
  width: 40px;
  height: 40px;
  place-items: center;
  color: var(--ink-secondary);
}

.card-arrow {
  display: grid;
  padding: 4px;
  place-items: center;
  border-radius: var(--radius-pill);
  color: var(--ink-muted);
  transition:
    transform var(--xiaoai-motion),
    color var(--xiaoai-motion);
}

.resource-card:hover .card-arrow {
  color: var(--brand-link);
  transform: translate(2px, -2px);
}

.card-stat-row {
  display: flex;
  align-items: baseline;
  gap: 6px;
  margin-top: 16px;
}

.card-count {
  color: var(--ink-primary);
  font-size: var(--font-size-page);
  font-weight: 600;
  letter-spacing: -0.02em;
  line-height: 1;
}

.card-unit {
  color: var(--ink-muted);
  font-size: var(--font-size-support);
}

.card-name {
  margin: 10px 0 0;
  overflow: hidden;
  color: var(--ink-primary);
  font-size: var(--font-size-section);
  font-weight: 600;
  line-height: 1.35;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.card-desc {
  margin: 10px 0 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-body);
  line-height: 1.55;
}

.card-summary {
  display: block;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.card-meta {
  display: block;
  margin-top: 4px;
  overflow: hidden;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.card-empty {
  padding: 40px 0;
}

@media (width < 1100px) {
  .resource-card-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (width < 768px) {
  .resource-card-grid {
    grid-template-columns: minmax(0, 1fr);
    gap: 16px;
  }
}
</style>
