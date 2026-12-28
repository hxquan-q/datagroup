<script setup lang="ts">
import { ChevronDown } from "@lucide/vue";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "~/components/ui/collapsible";
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import type { MetricVO } from "~/api/metric";
import PageSection from "~/components/common/PageSection.vue";
import type { InfoListItem } from "~/components/common/InfoList.vue";
import { metricDefinitionKind, metricDimensionRows } from "./metricCatalogState";

const props = defineProps<{ metric: MetricVO }>();
const { t } = useI18n();
const kind = computed(() => metricDefinitionKind(props.metric));

const expressions = computed<{ key: string; label?: string; code: string }[]>(() => {
  const { numerator_expression, denominator_expression, measure_expression, sql_template } =
    props.metric;
  if (kind.value === "ratio") {
    return [
      {
        key: "numerator",
        label: t("subjectWorkspace.metrics.numerator"),
        code: numerator_expression ?? "",
      },
      {
        key: "denominator",
        label: t("subjectWorkspace.metrics.denominator"),
        code: denominator_expression ?? "",
      },
    ];
  }
  const code = kind.value === "measure" ? measure_expression : sql_template;
  return code ? [{ key: kind.value, code }] : [];
});

const mapping = computed<InfoListItem[]>(() => {
  const { fact_schema, fact_table_name, time_field, time_zone, grain } = props.metric;
  const factTable = [fact_schema, fact_table_name].filter(Boolean).join(".");
  const timeField = time_field ? [time_field, time_zone].filter(Boolean).join(" · ") : "";
  return [
    {
      key: "factTable",
      label: t("metric.factTable"),
      value: factTable || null,
      mono: Boolean(factTable),
    },
    {
      key: "timeField",
      label: t("metric.timeField"),
      value: timeField || null,
      mono: Boolean(timeField),
    },
    { key: "grain", label: t("metric.grain"), value: grain },
  ];
});

const configuredMapping = computed(() => mapping.value.filter((row) => row.value));
const dimensions = computed(() => metricDimensionRows(props.metric));
const missingLabels = computed(() => {
  const labels = mapping.value.filter((row) => !row.value).map((row) => row.label);
  if (!dimensions.value.length) labels.push(t("metric.allowedDimensions"));
  return labels;
});
</script>

<template>
  <div class="metric-definition-body" aria-labelledby="metric-definition-title">
    <PageSection :level="3" compact-heading :title="t('subjectWorkspace.metrics.definition')">
      <p v-if="metric.description" class="definition-text">{{ metric.description }}</p>
      <p v-else class="definition-text is-muted">
        {{ t("subjectWorkspace.metrics.noDescription") }}
      </p>
    </PageSection>

    <PageSection
      v-if="configuredMapping.length"
      :level="3"
      compact-heading
      :title="t('subjectWorkspace.metrics.mapping')"
    >
      <InfoList layout="inline" :items="configuredMapping" />
    </PageSection>

    <PageSection :level="3" compact-heading :title="t('subjectWorkspace.metrics.expression')">
      <div v-if="expressions.length" class="expression-block">
        <div v-for="item in expressions" :key="item.key" class="expression-line">
          <span v-if="item.label" class="expression-label">{{ item.label }}</span>
          <pre>{{ item.code }}</pre>
        </div>
      </div>
      <p v-else class="definition-text is-muted">—</p>
    </PageSection>

    <div v-if="dimensions.length || metric.aliases?.length" class="definition-columns">
      <div v-if="dimensions.length" class="min-w-0">
        <PageSection :level="3" compact-heading :title="t('metric.allowedDimensions')">
          <dl class="dimension-list">
            <div v-for="item in dimensions" :key="item.name" class="dimension-row">
              <dt>{{ item.name }}</dt>
              <dd>
                <span v-if="item.field" class="inline-flex max-w-full items-center gap-1">
                  <code>{{ item.field }}</code>
                  <CopyButton
                    :text="item.field"
                    :label="t('common.copyNamed', { name: item.field })"
                  />
                </span>
                <span v-else>{{ t("subjectWorkspace.metrics.unmappedDimension") }}</span>
                <p v-if="item.description">{{ item.description }}</p>
              </dd>
            </div>
          </dl>
        </PageSection>
      </div>
      <div v-if="metric.aliases?.length" class="min-w-0">
        <PageSection :level="3" compact-heading :title="t('common.aliases')">
          <div class="chip-row">
            <el-tag
              v-for="alias in metric.aliases"
              :key="alias"
              size="small"
              type="info"
              class="semantic-alias-tag"
            >
              {{ alias }}
            </el-tag>
          </div>
        </PageSection>
      </div>
    </div>
    <Collapsible v-if="missingLabels.length" class="missing-fields">
      <CollapsibleTrigger class="missing-trigger">
        <ChevronDown aria-hidden="true" :size="15" />
        {{ t("subjectWorkspace.metrics.unconfiguredFields", { count: missingLabels.length }) }}
      </CollapsibleTrigger>
      <CollapsibleContent>
        <ul class="missing-labels">
          <li v-for="label in missingLabels" :key="label">{{ label }}</li>
        </ul>
      </CollapsibleContent>
    </Collapsible>
  </div>
</template>

<style scoped>
.metric-definition-body {
  container-type: inline-size;
  min-width: 0;
  padding: 12px;
}

.definition-text {
  margin: 0;
  color: var(--ink-primary);
  font-size: var(--font-size-body);
  line-height: 1.6;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.definition-text.is-muted {
  color: var(--ink-muted);
}

.expression-block {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 12px 16px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
}

.expression-line {
  display: flex;
  min-width: 0;
  align-items: baseline;
  gap: 12px;
}

.expression-label {
  flex: none;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}

.expression-line pre {
  min-width: 0;
  margin: 0;
  color: var(--ink-primary);
  font-family: var(--font-mono);
  font-size: var(--font-size-support);
  line-height: 1.6;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.definition-columns {
  display: grid;
  margin-top: 16px;
  grid-template-columns: minmax(0, 1fr);
  gap: 16px 24px;
}

@container (width >= 34rem) {
  .definition-columns:has(.dimension-list):has(.chip-row) {
    grid-template-columns: minmax(0, 2fr) minmax(11rem, 1fr);
  }
}

.chip-row {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.dimension-list {
  border-block-start: 1px solid var(--stroke-default);
}
.dimension-row {
  display: grid;
  min-width: 0;
  gap: 2px;
  padding: 8px 6px;
  border-block-end: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  overflow-wrap: anywhere;
  transition: background-color var(--xiaoai-motion);
}
.dimension-row:hover {
  background: var(--surface-subtle);
}
.dimension-row dt {
  color: var(--ink-heading);
  font-size: var(--font-size-body);
  font-weight: 600;
}
.dimension-row dd {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}
.dimension-row code {
  font-family: var(--font-mono);
}

.missing-fields {
  margin-top: 16px;
  border-block-start: 1px solid var(--stroke-default);
}
.missing-trigger {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: var(--list-row-height);
  color: var(--brand-link);
  cursor: pointer;
}
.missing-trigger[data-state="closed"] svg {
  transform: rotate(-90deg);
}
.missing-trigger:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: -2px;
}
.missing-labels {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 16px;
  padding-inline-start: 21px;
  color: var(--ink-secondary);
}
</style>
