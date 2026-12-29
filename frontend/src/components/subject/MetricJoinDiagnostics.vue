<script setup lang="ts">
import { ChevronDown } from "@lucide/vue";
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import type { MetricJoinPath, MetricJoinPlan } from "~/api/metric";
import { cardinalitySymbols } from "./conceptGraphLogic";
import { Button } from "~/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "~/components/ui/collapsible";

const props = defineProps<{ plan: MetricJoinPlan }>();
const { t, te } = useI18n();
const cardinalityLabel = (value: string) => {
  const key = `ontology.cardinalities.${value}`;
  return te(key) ? t(key) : value;
};
const reasons = computed(() => ({
  MISSING_ONE_HOP: t("metric.joinMissing"),
  AMBIGUOUS_ONE_HOP: t("metric.joinAmbiguous"),
  FAN_OUT: t("metric.joinFanOut"),
  INVALID_JOIN_COLUMN: t("metric.joinInvalidColumn"),
  MISSING_PATH: t("metric.joinNoPath"),
  AMBIGUOUS_PATH: t("metric.joinAmbiguous"),
  UNPROVEN_UNIQUENESS: t("metric.joinUnproven"),
  UNKNOWN_CARDINALITY: t("metric.joinUnknown"),
  CARDINALITY_CONFLICT: t("metric.joinConflict"),
  SEARCH_LIMIT: t("metric.joinLimit"),
  OUT_OF_SCOPE: t("metric.joinUnavailable"),
}));

const groups = computed(() => [
  ...props.plan.join_paths.map((path) => ({
    dimension: path.dimension,
    reason: "",
    failedStep: null,
    paths: [path],
  })),
  ...props.plan.join_rejections.map((rejection) => ({
    dimension: rejection.dimension,
    reason: reasons.value[rejection.code],
    failedStep: rejection.failed_step,
    paths: rejection.candidates,
  })),
]);

function pathLabel({ steps }: MetricJoinPath) {
  return [
    steps[0]?.from_concept || steps[0]?.fact_table,
    ...steps.map((step) => step.to_concept || step.dimension_table),
  ].join(" → ");
}

function column(schema: string | undefined, table: string, key: string) {
  return [schema, table, key].filter(Boolean).join(".");
}
</script>

<template>
  <div class="flex min-w-0 flex-col gap-3 wrap-anywhere">
    <p v-if="!groups.length" class="text-[var(--ink-secondary)]">{{ t("metric.joinNone") }}</p>
    <div
      v-for="group in groups"
      :key="group.dimension"
      class="min-w-0 rounded-lg border border-[var(--stroke-default)] bg-[var(--surface-default)] p-3"
    >
      <p class="font-semibold text-[var(--ink-heading)]">{{ group.dimension }}</p>
      <p v-if="group.reason" class="mt-1 text-[var(--ink-secondary)]" role="status">
        <strong v-if="group.failedStep" class="me-1 text-[var(--ink-heading)]">
          {{ t("metric.joinFailedStep", { index: group.failedStep }) }}
        </strong>
        {{ group.reason }}
      </p>
      <Collapsible
        v-for="(path, index) in group.paths"
        :key="path.steps.map((step) => step.table_relation_id).join('/') + '-' + index"
        data-join-path
      >
        <CollapsibleTrigger as-child>
          <Button
            variant="link"
            type="button"
            class="group min-h-8 w-full justify-start text-start whitespace-normal"
          >
            <ChevronDown
              :stroke-width="1.75"
              aria-hidden="true"
              class="transition-transform group-data-[state=open]:rotate-180"
            />
            <span
              v-if="group.paths.length > 1"
              class="shrink-0 text-xs text-[var(--ink-secondary)]"
            >
              {{ t("metric.joinCandidate", { index: index + 1 }) }}
            </span>
            <span>{{ pathLabel(path) }}</span>
          </Button>
        </CollapsibleTrigger>
        <CollapsibleContent>
          <ol class="grid gap-2 border-s border-[var(--stroke-default)] py-1 ps-4">
            <li v-for="(step, position) in path.steps" :key="position" class="grid min-w-0 gap-1">
              <div class="flex flex-wrap items-center gap-2">
                <StatusBadge v-if="group.failedStep === position + 1" tone="warning">
                  {{ t("metric.joinFailedStep", { index: group.failedStep }) }}
                </StatusBadge>
                <span v-if="step.relation_name">{{ step.relation_name }}</span>
                <span
                  v-if="step.cardinality"
                  :title="cardinalityLabel(step.cardinality)"
                  class="text-xs text-[var(--ink-secondary)]"
                  >{{ cardinalitySymbols[step.cardinality] ?? step.cardinality }}</span
                >
              </div>
              <code class="wrap-anywhere text-xs text-[var(--ink-secondary)]"
                >{{ column(step.fact_schema, step.fact_table, step.fact_column) }} →
                {{
                  column(step.dimension_schema, step.dimension_table, step.dimension_column)
                }}</code
              >
            </li>
          </ol>
        </CollapsibleContent>
      </Collapsible>
    </div>
  </div>
</template>
