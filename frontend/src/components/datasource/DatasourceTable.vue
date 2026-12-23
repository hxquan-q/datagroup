<script setup lang="ts">
import { useMediaQuery } from "@vueuse/core";
import { useI18n } from "vue-i18n";
import type { RouteLocationRaw } from "vue-router";
import type { DatasourceVO } from "~/api/datasource";
import { formatDateTime } from "~/composables/datetime";
import { useTableDensity } from "~/composables/responsiveTable";
import ListIdentityCell from "~/components/common/ListIdentityCell.vue";
import DatasourceRowActions from "./DatasourceRowActions.vue";

defineProps<{
  data: DatasourceVO[];
  to: (source: DatasourceVO) => RouteLocationRaw;
  /** Id of the data source whose package is downloading. */
  exporting?: string | null;
}>();
const emit = defineEmits<{
  edit: [datasource: DatasourceVO];
  delete: [datasource: DatasourceVO];
  authorize: [datasource: DatasourceVO];
  export: [datasource: DatasourceVO];
}>();

const { t } = useI18n();
const { compactColumns } = useTableDensity();
const mobile = useMediaQuery("(width < 768px)");

function sourceSummary(source: DatasourceVO): string {
  const schema = source.default_schema?.trim();
  if (schema) return schema;
  const description = source.description?.trim();
  if (description) return description;
  return source.id;
}
</script>

<template>
  <ul v-if="mobile" class="source-rows" :aria-label="t('datasource.catalog.listLabel')">
    <li v-for="item in data" :key="item.id" class="source-mobile-row">
      <div class="min-w-0">
        <ListIdentityCell :label="item.name" :to="to(item)">
          <template #meta>
            <span class="min-w-0 truncate" :title="`${sourceSummary(item)} · ID: ${item.id}`">{{
              sourceSummary(item)
            }}</span>
          </template>
        </ListIdentityCell>
        <p class="source-meta">
          <StatusBadge variant="tag">{{ item.type }}</StatusBadge>
          <span v-if="item.table_count !== undefined">{{
            t("datasource.catalog.tableCount", { count: item.table_count })
          }}</span>
        </p>
        <p v-if="item.description" class="source-description" :title="item.description">
          {{ item.description }}
        </p>
      </div>
      <DatasourceRowActions
        :id="item.id"
        :name="item.name"
        :destination="to(item)"
        :exporting="Boolean(exporting)"
        @edit="emit('edit', item)"
        @authorize="emit('authorize', item)"
        @export="emit('export', item)"
        @delete="emit('delete', item)"
      />
    </li>
  </ul>
  <el-table v-else :data="data" row-key="id" class="console-list-table w-full">
    <!-- @vue-generic {DatasourceVO} -->
    <el-table-column :label="t('common.name')" min-width="210">
      <template #default="{ row }"
        ><ListIdentityCell :label="row.name" :to="to(row)">
          <template #meta>
            <span class="min-w-0 truncate" :title="`${sourceSummary(row)} · ID: ${row.id}`">{{
              sourceSummary(row)
            }}</span>
          </template>
        </ListIdentityCell></template
      >
    </el-table-column>
    <el-table-column :label="t('common.type')" min-width="112">
      <template #default="{ row }"
        ><StatusBadge variant="tag">{{ row.type }}</StatusBadge></template
      >
    </el-table-column>
    <el-table-column :label="t('datasource.catalog.importedTables')" min-width="116" align="right">
      <template #default="{ row }"
        ><span class="tabular-nums">{{ row.table_count ?? "—" }}</span></template
      >
    </el-table-column>
    <el-table-column v-if="!compactColumns" :label="t('common.description')" min-width="260">
      <template #default="{ row }"><ListCellText :value="row.description" /></template>
    </el-table-column>
    <el-table-column v-if="!compactColumns" :label="t('common.createdBy')" min-width="104">
      <template #default="{ row }"><ListCellText :value="row.created_user_name" /></template>
    </el-table-column>
    <el-table-column :label="t('common.updatedAt')" min-width="150">
      <template #default="{ row }">{{ formatDateTime(row.updated_at) }}</template>
    </el-table-column>
    <!-- @vue-generic {DatasourceVO} -->
    <el-table-column
      class-name="console-action-column"
      :label="t('common.actions')"
      :width="64"
      fixed="right"
      align="right"
    >
      <template #default="{ row }">
        <DatasourceRowActions
          :id="row.id"
          :name="row.name"
          :destination="to(row)"
          :exporting="Boolean(exporting)"
          @edit="emit('edit', row)"
          @authorize="emit('authorize', row)"
          @export="emit('export', row)"
          @delete="emit('delete', row)"
        />
      </template>
    </el-table-column>
  </el-table>
</template>

<style scoped>
.source-rows {
  display: grid;
  min-width: 0;
}
.source-mobile-row {
  display: grid;
  min-width: 0;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: start;
  gap: 8px;
  padding: 12px 10px 12px 16px;
}
.source-mobile-row + .source-mobile-row {
  border-block-start: 1px solid var(--stroke-default);
}
.source-mobile-row :deep(.identity-link) {
  font-weight: 600;
}
.source-meta {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px 8px;
  margin-block-start: 6px;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}
.source-description {
  display: -webkit-box;
  overflow: hidden;
  margin-block-start: 4px;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
</style>
