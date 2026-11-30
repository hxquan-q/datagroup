<script setup lang="ts">
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import type { MetricJoinPath, MetricJoinPlan } from "~/api/metric";

defineProps<{ plan: MetricJoinPlan }>();
const { t } = useI18n();
const reasons = computed(() => ({
  MISSING_ONE_HOP: t("metric.joinMissing"),
  AMBIGUOUS_ONE_HOP: t("metric.joinAmbiguous"),
  FAN_OUT: t("metric.joinFanOut"),
  INVALID_JOIN_COLUMN: t("metric.joinInvalidColumn"),
}));

function pathLabel(path: MetricJoinPath) {
  const fact = [path.fact_schema, path.fact_table, path.fact_column].filter(Boolean).join(".");
  const dimension = [path.dimension_schema, path.dimension_table, path.dimension_column].filter(Boolean).join(".");
  return `${fact} → ${dimension}`;
}
</script>

<template>
  <div class="flex flex-col gap-3">
    <p v-if="!plan.join_paths.length && !plan.join_rejections.length" class="text-sm text-[var(--ep-text-color-secondary)]">
      {{ t("metric.joinNone") }}
    </p>
    <ul v-if="plan.join_paths.length" class="flex flex-col gap-2">
      <li v-for="path in plan.join_paths" :key="pathLabel(path)" class="flex flex-wrap items-center gap-2">
        <code class="break-all text-xs">{{ pathLabel(path) }}</code>
        <el-tag v-if="path.cardinality" size="small" type="info">{{ path.cardinality }}</el-tag>
      </li>
    </ul>
    <el-alert v-for="rejection in plan.join_rejections" :key="rejection.dimension"
      type="warning" :closable="false" :title="`${rejection.dimension}: ${reasons[rejection.code]}`">
      <ul v-if="rejection.candidates.length" class="flex flex-col gap-1">
        <li v-for="path in rejection.candidates" :key="pathLabel(path)">
          <code class="break-all text-xs">{{ pathLabel(path) }} ({{ path.cardinality }})</code>
        </li>
      </ul>
    </el-alert>
    <p v-if="plan.join_paths.length" class="text-xs text-[var(--ep-text-color-secondary)]">
      {{ t("metric.joinDeclarationHint") }}
    </p>
  </div>
</template>
