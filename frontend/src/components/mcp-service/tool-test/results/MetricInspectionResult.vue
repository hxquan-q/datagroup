<script setup lang="ts">
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import type { MetricInspection } from "~/api/mcp-tool-test";
import MetricJoinDiagnostics from "~/components/subject/MetricJoinDiagnostics.vue";

defineProps<{ data: MetricInspection }>();
const { t } = useI18n();
const grainLabels = computed(() => ({
  day: t("mcpService.toolTest.grain_day"),
  week: t("mcpService.toolTest.grain_week"),
  month: t("mcpService.toolTest.grain_month"),
}));
</script>

<template>
  <div class="inspection-result flex flex-col gap-4">
    <div class="detail-section">
      <div class="section-caption">{{ t("mcpService.toolTest.metricDefinition") }}</div>
      <dl class="inspection-list">
        <div>
          <dt>{{ t("mcpService.toolTest.metricId") }}</dt>
          <dd class="font-mono break-all">{{ data.metric.metric_id }}</dd>
        </div>
        <div>
          <dt>{{ t("mcpService.toolTest.metricCode") }}</dt>
          <dd>{{ data.metric.code }}</dd>
        </div>
        <div>
          <dt>{{ t("mcpService.toolTest.metricName") }}</dt>
          <dd>{{ data.metric.name }}</dd>
        </div>
        <div>
          <dt>{{ t("mcpService.toolTest.measureExpression") }}</dt>
          <dd class="font-mono">{{ data.metric.measure_expression || "—" }}</dd>
        </div>
        <div>
          <dt>{{ t("mcpService.toolTest.factTable") }}</dt>
          <dd class="font-mono">{{ data.metric.fact_table_name || "—" }}</dd>
        </div>
        <div>
          <dt>{{ t("mcpService.toolTest.metricTimeField") }}</dt>
          <dd class="font-mono">{{ data.metric.time_field || "—" }}</dd>
        </div>
        <div>
          <dt>{{ t("mcpService.toolTest.availableGrains") }}</dt>
          <dd>{{ data.available_grains.map((grain) => grainLabels[grain]).join(" / ") || "—" }}</dd>
        </div>
        <div>
          <dt>{{ t("mcpService.toolTest.filterableFields") }}</dt>
          <dd class="font-mono">{{ data.filterable_fields.join(", ") || "—" }}</dd>
        </div>
      </dl>
    </div>

    <div v-if="data.dimensions.length" class="detail-section">
      <div class="section-caption">{{ t("mcpService.toolTest.dimensions") }}</div>
      <el-table :data="data.dimensions" class="console-responsive-table console-list-table">
        <el-table-column prop="name" :label="t('semantic.name')" min-width="110">
          <template #default="{ row }"><ListCellText :value="row.name" /></template>
        </el-table-column>
        <el-table-column
          prop="table_name"
          :label="t('mcpService.toolTest.dimensionTable')"
          min-width="130"
        >
          <template #default="{ row }"><ListCellText :value="row.table_name" mono /></template>
        </el-table-column>
        <el-table-column
          prop="column"
          :label="t('mcpService.toolTest.dimensionColumn')"
          min-width="110"
        >
          <template #default="{ row }"><ListCellText :value="row.column" mono /></template>
        </el-table-column>
      </el-table>
    </div>

    <div
      v-if="data.join_paths.length || data.join_rejections.length"
      class="detail-section min-w-0"
    >
      <div class="section-caption">{{ t("mcpService.toolTest.joinPaths") }}</div>
      <MetricJoinDiagnostics :plan="data" />
    </div>

    <div v-if="data.parameters.length" class="detail-section">
      <div class="section-caption">{{ t("mcpService.toolTest.parameters") }}</div>
      <el-table :data="data.parameters" class="console-responsive-table console-list-table">
        <el-table-column prop="name" :label="t('semantic.name')" min-width="110">
          <template #default="{ row }"><ListCellText :value="row.name" /></template>
        </el-table-column>
        <el-table-column prop="type" :label="t('mcpService.toolTest.typeHeader')" width="90">
          <template #default="{ row }"><ListCellText :value="row.type" mono /></template>
        </el-table-column>
        <el-table-column :label="t('mcpService.toolTest.required')" width="90">
          <template #default="{ row }">{{ row.required ? "✓" : "—" }}</template>
        </el-table-column>
      </el-table>
    </div>

    <div v-if="data.example" class="detail-section">
      <div class="section-caption">{{ t("mcpService.toolTest.exampleInvocation") }}</div>
      <pre class="example-pre">{{ JSON.stringify(data.example.arguments, null, 2) }}</pre>
    </div>
  </div>
</template>

<style scoped>
.section-caption {
  font-size: var(--font-size-support);
  font-weight: 600;
  color: var(--ep-text-color-secondary);
  margin-bottom: 8px;
}
.inspection-list {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 8px 16px;
  margin: 0;
}
.inspection-list dt {
  font-size: var(--font-size-support);
  color: var(--ep-text-color-secondary);
}
.inspection-list dd {
  font-size: var(--font-size-body);
  margin: 0;
  color: var(--ep-text-color-primary);
}
.example-pre {
  font-family: monospace;
  font-size: var(--font-size-support);
  background: var(--ep-fill-color-light);
  border-radius: var(--radius-control);
  padding: 10px 12px;
  margin: 0;
  white-space: pre-wrap;
  word-break: break-word;
}
</style>
