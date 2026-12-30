<script setup lang="ts">
import { Empty, EmptyHeader, EmptyDescription } from "~/components/ui/empty";
import { useI18n } from "vue-i18n";
import { CircleCheck, Menu, Coins } from "@lucide/vue";
import type { SearchHit } from "~/api/mcp-tool-test";
import { useSystemStore } from "~/stores/system";
import { hasDistinctDescription } from "~/utils/display-text";

defineProps<{ data: SearchHit }>();

const { t } = useI18n();
const systemStore = useSystemStore();

const getDbTypeLabel = (type?: string) => {
  if (!type) return "";
  return systemStore.supportedDatabaseTypes.find((item) => item.type === type)?.label || type;
};
</script>

<template>
  <div v-if="data.metrics?.length" class="mb-6">
    <div class="result-section-header">
      <Coins class="text-[var(--brand-link)]" :size="16" aria-hidden="true" />
      <span>{{ t("mcpService.toolTest.matchMetrics") }} ({{ data.metrics.length }})</span>
    </div>
    <div
      v-for="metric in data.metrics"
      :key="metric.metric_id"
      class="p-3 rounded mb-2 bg-[var(--ep-fill-color-lighter)]"
    >
      <div class="flex items-center gap-2 flex-wrap">
        <span class="font-semibold text-sm">{{ metric.name }}</span>
        <code
          v-if="metric.code !== metric.name"
          class="wrap-anywhere text-xs text-[var(--ink-secondary)]"
          >{{ metric.code }}</code
        >
        <span v-if="metric.owner" class="text-xs text-[var(--ep-text-color-placeholder)]">{{
          metric.owner
        }}</span>
      </div>
      <p
        v-if="hasDistinctDescription(metric.description, metric.name, metric.code)"
        class="text-sm mt-1 text-[var(--ep-text-color-secondary)]"
      >
        {{ metric.description }}
      </p>
      <pre v-if="metric.call_example" class="metric-example">{{
        JSON.stringify(metric.call_example, null, 2)
      }}</pre>
    </div>
  </div>
  <div v-if="data.terms?.length" class="mb-6">
    <div class="result-section-header">
      <Menu class="text-[var(--brand-link)]" :size="16" aria-hidden="true" />
      <span>{{ t("mcpService.toolTest.matchTerms") }} ({{ data.terms.length }})</span>
    </div>
    <div
      v-for="term in data.terms"
      :key="`${term.name}-${term.subject_name}`"
      class="p-3 rounded mb-2 bg-[var(--ep-fill-color-lighter)]"
    >
      <div class="flex items-center gap-2">
        <span class="font-semibold text-sm">{{ term.name }}</span>
        <span class="text-xs text-[var(--ep-text-color-placeholder)]">{{ term.subject_name }}</span>
      </div>
      <p v-if="term.description" class="text-sm mt-1 text-[var(--ep-text-color-secondary)]">
        {{ term.description }}
      </p>
    </div>
  </div>
  <div class="mb-1">
    <div class="result-section-header">
      <Coins class="text-[var(--brand-link)]" :size="16" aria-hidden="true" />
      <span>{{ t("mcpService.toolTest.matchSources") }}</span>
    </div>
  </div>
  <div v-if="data.data_sources">
    <template v-for="ds in data.data_sources" :key="ds.id">
      <div
        class="ds-card border border-[var(--ep-border-color-lighter)] rounded-lg mb-3 overflow-hidden"
      >
        <div
          class="ds-header flex items-center justify-between bg-[var(--ep-fill-color-lighter)] px-4 py-3"
        >
          <div class="flex items-center gap-2 flex-wrap">
            <span class="font-semibold text-sm">{{ ds.name }}</span>
            <span v-if="ds.db_type" class="text-xs text-[var(--ink-secondary)]">{{
              getDbTypeLabel(ds.db_type)
            }}</span>
          </div>
          <span class="text-xs text-(--ink-secondary)">
            {{ ds.tables.length }} {{ t("mcpService.toolTest.tables") }}
          </span>
        </div>
        <div
          v-if="ds.description"
          class="text-xs text-[var(--ep-text-color-secondary)] px-4 py-1.5 bg-[var(--ep-bg-color)]"
        >
          {{ ds.description }}
        </div>
        <div class="ds-body px-3 pb-3 pt-2 flex flex-col gap-2">
          <template v-for="tbl in ds.tables" :key="tbl.table">
            <div class="border border-[var(--ep-border-color-lighter)] rounded-md overflow-hidden">
              <div
                class="flex items-center gap-1.5 text-xs font-semibold text-[var(--ep-text-color-secondary)] bg-[var(--ep-fill-color)] py-1.5 px-3"
              >
                <CircleCheck class="text-[var(--ep-color-success)]" :size="16" aria-hidden="true" />
                <span
                  ><span class="text-[var(--ep-text-color-placeholder)] font-normal">{{
                    tbl.schema ? tbl.schema + "." : ""
                  }}</span
                  >{{ tbl.table }}</span
                >
                <span
                  v-if="tbl.description"
                  class="font-normal text-[var(--ep-text-color-placeholder)] ml-1"
                >
                  — {{ tbl.description }}</span
                >
              </div>
              <el-table
                v-if="tbl.columns?.length"
                :data="tbl.columns"
                class="console-responsive-table console-list-table"
              >
                <el-table-column
                  prop="name"
                  :label="t('mcpService.toolTest.columnHeader')"
                  min-width="120"
                >
                  <template #default="{ row }"><ListCellText :value="row.name" /></template>
                </el-table-column>
                <el-table-column
                  prop="type"
                  :label="t('mcpService.toolTest.typeHeader')"
                  width="100"
                >
                  <template #default="{ row }"><ListCellText :value="row.type" mono /></template>
                </el-table-column>
                <el-table-column
                  prop="comment"
                  :label="t('mcpService.toolTest.commentHeader')"
                  min-width="100"
                >
                  <template #default="{ row }"><ListCellText :value="row.comment" /></template>
                </el-table-column>
                <el-table-column :label="t('mcpService.toolTest.aliasesHeader')" min-width="120">
                  <template #default="{ row }">
                    <AliasOverflowCell :aliases="row.aliases" :owner-name="row.name" />
                  </template>
                </el-table-column>
                <el-table-column
                  :label="t('mcpService.toolTest.sampleValuesHeader')"
                  min-width="120"
                >
                  <template #default="{ row }">
                    <AliasOverflowCell
                      :aliases="row.sample_values"
                      :owner-name="row.name"
                      :detail-title="t('mcpService.toolTest.sampleValuesHeader')"
                    />
                  </template>
                </el-table-column>
              </el-table>
            </div>
          </template>
        </div>
      </div>
    </template>
  </div>
  <Empty v-if="!data.data_sources?.length && !data.terms?.length && !data.metrics?.length"
    ><EmptyHeader
      ><EmptyDescription>{{ t("mcpService.toolTest.emptyResult") }}</EmptyDescription></EmptyHeader
    ></Empty
  >
</template>

<style scoped>
/* ── Search hit layout ── */
.result-section-header {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: var(--font-size-body);
  font-weight: 600;
  color: var(--ep-text-color-primary);
  margin-bottom: 12px;
}
.ds-card {
  background: var(--ep-bg-color);
}
.ds-header {
  border-bottom: 1px solid var(--ep-border-color-lighter);
}
.ds-body {
  background: var(--ep-bg-color);
}
.metric-example {
  margin-top: 8px;
  padding: 8px;
  border-radius: var(--radius-control);
  background: var(--ep-bg-color);
  color: var(--ep-text-color-secondary);
  font-size: var(--font-size-support);
  overflow-x: auto;
}
</style>
