<script setup lang="ts">
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import type { RouteLocationRaw } from "vue-router";
import { Layers } from "@lucide/vue";
import type { SubjectVO } from "~/api/subject";

const props = defineProps<{
  subjects: SubjectVO[];
  hasFilter?: boolean;
  /** Destination of one card; the list state is carried by the caller. */
  to: (subject: SubjectVO) => RouteLocationRaw;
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
  <ResourceCardGrid :count="subjects.length" :empty="emptyDescription">
    <ResourceCard v-for="subject in subjects" :key="subject.id" :to="to(subject)">
      <template #icon><Layers :size="20" :stroke-width="1.75" /></template>
      <div class="card-stat-row">
        <span class="card-count">{{ subject.table_count ?? 0 }}</span>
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
    </ResourceCard>
  </ResourceCardGrid>
</template>
