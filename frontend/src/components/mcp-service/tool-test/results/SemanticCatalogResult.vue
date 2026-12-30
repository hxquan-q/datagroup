<script setup lang="ts">
import { Empty, EmptyHeader, EmptyDescription } from "~/components/ui/empty";
import { useI18n } from "vue-i18n";
import { Coins, Network } from "@lucide/vue";
import type { SemanticCatalog } from "~/api/mcp-tool-test";

defineProps<{ data: SemanticCatalog }>();
const { t, te } = useI18n();

const cardinalityLabel = (value: string) => {
  const key = `ontology.cardinalities.${value}`;
  return te(key) ? t(key) : value;
};

function grainLabel(value?: string) {
  if (!value) return "";
  const labels: Record<string, string> = {
    day: t("mcpService.toolTest.grainShort.day"),
    week: t("mcpService.toolTest.grainShort.week"),
    month: t("mcpService.toolTest.grainShort.month"),
  };
  return labels[value.toLowerCase()] ?? value;
}
</script>

<template>
  <div class="flex flex-col gap-6">
    <section v-if="data.metrics.length">
      <div class="result-section-header">
        <Coins class="text-[var(--brand-link)]" :size="16" aria-hidden="true" />
        <span>{{ t("mcpService.toolTest.matchMetrics") }} ({{ data.metrics.length }})</span>
      </div>
      <el-table
        :data="data.metrics"
        class="console-responsive-table console-list-table"
        max-height="430"
      >
        <el-table-column :label="t('mcpService.toolTest.metric')" min-width="170">
          <template #default="{ row }">
            <ListIdentityCell :label="row.name" :identifier="row.code" />
          </template>
        </el-table-column>
        <el-table-column :label="t('mcpService.toolTest.metricOwnerLabel')" min-width="100">
          <template #default="{ row }"><ListCellText :value="row.owner" /></template>
        </el-table-column>
        <el-table-column
          prop="metric_id"
          :label="t('mcpService.toolTest.metricId')"
          min-width="140"
        >
          <template #default="{ row }"><ListCellText :value="row.metric_id" mono /></template>
        </el-table-column>
        <el-table-column prop="grain" :label="t('mcpService.toolTest.metricGrain')" width="64">
          <template #default="{ row }"><ListCellText :value="grainLabel(row.grain)" /></template>
        </el-table-column>
        <el-table-column :label="t('mcpService.toolTest.dimensions')" min-width="110">
          <template #default="{ row }">
            <ListCellText :value="(row.allowed_dimensions || []).join(', ') || null" />
          </template>
        </el-table-column>
        <el-table-column
          prop="revision"
          :label="t('mcpService.toolTest.metricRevisionShort')"
          width="60"
        />
      </el-table>
    </section>
    <section v-if="data.relations.length">
      <div class="result-section-header">
        <Network class="text-[var(--brand-link)]" :size="16" aria-hidden="true" />
        <span>{{ t("mcpService.toolTest.matchRelations") }} ({{ data.relations.length }})</span>
      </div>
      <el-table
        :data="data.relations"
        class="console-responsive-table console-list-table"
        max-height="430"
      >
        <el-table-column :label="t('relation.factColumn')" min-width="200">
          <template #default="{ row }">
            <ListCellText :value="`${row.fact_table_name}.${row.fact_column}`" mono />
          </template>
        </el-table-column>
        <el-table-column :label="t('relation.dimensionColumn')" min-width="200">
          <template #default="{ row }">
            <ListCellText :value="`${row.dimension_table_name}.${row.dimension_column}`" mono />
          </template>
        </el-table-column>
        <el-table-column :label="t('relation.cardinality')" width="120">
          <template #default="{ row }"
            ><ListCellText :value="cardinalityLabel(row.cardinality)"
          /></template>
        </el-table-column>
      </el-table>
    </section>
    <Empty v-if="!data.metrics.length && !data.relations.length"
      ><EmptyHeader
        ><EmptyDescription>{{
          t("mcpService.toolTest.emptySemanticCatalog")
        }}</EmptyDescription></EmptyHeader
      ></Empty
    >
  </div>
</template>

<style scoped>
.result-section-header {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: var(--font-size-body);
  font-weight: 600;
  color: var(--ep-text-color-primary);
  margin-bottom: 12px;
}
</style>
