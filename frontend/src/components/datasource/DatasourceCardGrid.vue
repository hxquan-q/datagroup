<script setup lang="ts">
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import type { RouteLocationRaw } from "vue-router";
import { Database } from "@lucide/vue";
import type { DatasourceVO } from "~/api/datasource";

const props = defineProps<{
  datasources: DatasourceVO[];
  hasFilter?: boolean;
  /** Destination of one card; the list state is carried by the caller. */
  to: (datasource: DatasourceVO) => RouteLocationRaw;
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
  <ResourceCardGrid :count="datasources.length" :empty="emptyDescription">
    <ResourceCard v-for="datasource in datasources" :key="datasource.id" :to="to(datasource)">
      <template #icon><Database :size="20" :stroke-width="1.75" aria-hidden="true" /></template>
      <div class="card-stat-row">
        <span class="card-count">{{ datasource.table_count ?? 0 }}</span>
        <span class="card-unit">{{ t("common.tableUnit") }}</span>
      </div>

      <h3 class="card-name" :title="datasource.name">{{ datasource.name }}</h3>
      <p class="card-desc">
        <span class="card-summary font-mono" :title="datasource.jdbc_url">{{
          datasource.jdbc_url
        }}</span>
        <span class="card-meta" :title="metaText(datasource)">{{ metaText(datasource) }}</span>
      </p>
    </ResourceCard>
  </ResourceCardGrid>
</template>
