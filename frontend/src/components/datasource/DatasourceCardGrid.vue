<script setup lang="ts">
import { useI18n } from "vue-i18n";
import type { RouteLocationRaw } from "vue-router";
import { Database } from "@lucide/vue";
import type { DatasourceVO } from "~/api/datasource";
import DatasourceRowActions from "./DatasourceRowActions.vue";

defineProps<{
  data: DatasourceVO[];
  exporting?: string | null;
  to: (datasource: DatasourceVO) => RouteLocationRaw;
}>();

const emit = defineEmits<{
  edit: [datasource: DatasourceVO];
  delete: [datasource: DatasourceVO];
  export: [datasource: DatasourceVO];
}>();
const { t } = useI18n();

function metaText(datasource: DatasourceVO): string {
  const parts = [datasource.type];
  if (datasource.default_schema) {
    parts.push(datasource.default_schema);
  }
  return parts.join(" · ");
}
</script>

<template>
  <ResourceCardGrid :count="data.length" :empty="t('datasource.emptyList')">
    <ResourceCard
      v-for="datasource in data"
      :key="datasource.id"
      :name="datasource.name"
      :to="to(datasource)"
    >
      <template #icon>
        <Database
          :size="20"
          :stroke-width="1.75"
          class="shrink-0 text-text-secondary"
          aria-hidden="true"
        />
      </template>
      <template #actions>
        <DatasourceRowActions
          :name="datasource.name"
          :destination="to(datasource)"
          :exporting="Boolean(exporting)"
          @edit="emit('edit', datasource)"
          @export="emit('export', datasource)"
          @delete="emit('delete', datasource)"
        />
      </template>
      <div class="card-stat-row">
        <span class="card-count">{{ datasource.table_count ?? 0 }}</span>
        <span class="card-unit">{{ t("common.tableUnit") }}</span>
      </div>
      <p class="card-desc">
        <span class="card-summary font-mono" :title="datasource.jdbc_url">{{
          datasource.jdbc_url
        }}</span>
        <span class="card-meta" :title="metaText(datasource)">{{ metaText(datasource) }}</span>
      </p>
    </ResourceCard>
  </ResourceCardGrid>
</template>
