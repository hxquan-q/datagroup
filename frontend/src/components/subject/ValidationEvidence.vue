<script setup lang="ts">
import { useQuery } from "@tanstack/vue-query";
import { ArrowUpRight, Database } from "@lucide/vue";
import { computed, toDisplayString } from "vue";
import { useI18n } from "vue-i18n";
import { useRoute } from "vue-router";
import { normalizeError } from "~/api/error";
import { allPages } from "~/api/http";
import { getMetric } from "~/api/metric";
import { subjectKeys } from "~/api/query-keys";
import { listTableInfos } from "~/api/tableinfo";
import type { ValidationCaseVO } from "~/api/validation-case";
import PageSection from "~/components/common/PageSection.vue";
import { qualifiedTableName } from "~/utils/table-name";
import { Button } from "~/components/ui/button";
import {
  findSourceTable,
  metricSourceTables,
  resultPreview,
  safeEvidence,
} from "./validation-evidence";

const props = defineProps<{ check: ValidationCaseVO }>();
const { t } = useI18n();
const route = useRoute();
const evidence = computed(() => safeEvidence(props.check.last_evidence));
const preview = computed(() => (evidence.value ? resultPreview(evidence.value) : undefined));

const metricQuery = useQuery({
  queryKey: computed(
    () =>
      [
        ...subjectKeys.metric(props.check.subject_id, props.check.metric_id),
        "validation-evidence",
      ] as const,
  ),
  queryFn: async ({ queryKey: [, subject, , id], signal }) => {
    const metric = await getMetric(id, signal);
    return metric.id === id && metric.subject_id === subject ? metric : null;
  },
  enabled: computed(() => Boolean(props.check.metric_id)),
  meta: { inlineError: true },
  retry: false,
});
const metric = computed(() => (metricQuery.isError.value ? undefined : metricQuery.data.value));
const groups = computed(() => (metric.value ? metricSourceTables(metric.value) : []));
const sourceId = computed(() => metric.value?.data_source_id || "");
const catalog = useQuery({
  queryKey: computed(() => ["validation-evidence-table-targets", sourceId.value] as const),
  queryFn: ({ queryKey: [, source], signal }) =>
    allPages((page) => listTableInfos(source, page, 100, undefined, signal)),
  enabled: computed(() => Boolean(sourceId.value && groups.value.length)),
  staleTime: 0,
  meta: { inlineError: true },
  retry: false,
});
const metricMissing = computed(() =>
  [403, 404].includes(normalizeError(metricQuery.error.value).status),
);
const catalogDenied = computed(() =>
  [403, 404].includes(normalizeError(catalog.error.value).status),
);
const tables = computed(() =>
  groups.value.map((group) => {
    const target =
      catalog.isSuccess.value && !catalog.isFetching.value
        ? findSourceTable(group, sourceId.value, catalog.data.value ?? [])
        : undefined;
    return {
      ...group,
      label: qualifiedTableName(group),
      target: target
        ? {
            path: `/datasources/${encodeURIComponent(sourceId.value)}/tables`,
            query: { table: target.id },
          }
        : undefined,
    };
  }),
);
const staleDefinition = computed(
  () =>
    props.check.last_metric_revision != null &&
    metric.value?.revision != null &&
    props.check.last_metric_revision !== metric.value.revision,
);
const metricLink = computed(() =>
  metric.value
    ? {
        path: `/subjects/${encodeURIComponent(props.check.subject_id)}/metrics`,
        query: { ...route.query, metric: props.check.metric_id, metric_view: undefined },
      }
    : undefined,
);
</script>

<template>
  <div class="quality-evidence">
    <PageSection
      :level="3"
      :title="t('validation.evidenceView.output')"
      :description="t('validation.evidenceView.outputHelp')"
    >
      <div v-if="preview" class="quality-result">
        <p
          v-if="preview.rowCount !== undefined"
          class="quality-result-summary flex flex-wrap gap-x-3"
        >
          {{ t("validation.evidenceView.returned", { count: preview.rowCount }) }}
          <span v-if="preview.truncated" class="text-muted-foreground">
            {{ t("validation.evidenceView.truncated") }}
          </span>
        </p>
        <p v-if="preview.redacted" class="quality-evidence-note">
          {{ t("validation.evidenceView.redacted") }}
        </p>
        <div
          v-if="preview.fields.length && preview.rows.length"
          class="quality-sample-scroll"
          tabindex="0"
          role="region"
          :aria-label="t('validation.evidenceView.samples')"
        >
          <table class="quality-sample">
            <caption class="sr-only">
              {{
                t("validation.evidenceView.samples")
              }}
            </caption>
            <thead>
              <tr>
                <th v-for="(field, i) in preview.fields" :key="i" scope="col">
                  {{ field || t("validation.evidenceView.unnamed", { n: i + 1 }) }}
                </th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="(row, i) in preview.rows" :key="i">
                <td v-for="(_, j) in preview.fields" :key="j">
                  {{ row[j] == null ? "—" : toDisplayString(row[j]) }}
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <ul
          v-else-if="preview.fields.length"
          class="quality-field-tags"
          :aria-label="t('validation.evidenceView.columns')"
        >
          <li v-for="(field, i) in preview.fields" :key="i">
            <code>{{ field || t("validation.evidenceView.unnamed", { n: i + 1 }) }}</code>
          </li>
        </ul>
        <p v-if="!preview.fields.length && !preview.redacted" class="quality-evidence-note">
          {{ t("validation.evidenceView.noColumns") }}
        </p>
        <details>
          <summary class="cursor-pointer text-sm">{{ t("validation.evidenceView.raw") }}</summary>
          <pre class="quality-evidence-json">{{ JSON.stringify(evidence, null, 2) }}</pre>
        </details>
      </div>
      <p v-else class="quality-evidence-note">{{ t("validation.evidenceView.noResult") }}</p>
    </PageSection>
    <PageSection
      :level="3"
      :title="t('validation.evidenceView.sources')"
      :description="t('validation.evidenceView.sourcesHelp')"
    >
      <div class="quality-result">
        <p v-if="metricQuery.isPending.value" class="quality-evidence-note" role="status">
          {{ t("validation.evidenceView.loading") }}
        </p>
        <div v-else-if="metricQuery.isError.value && !metricMissing" class="quality-evidence-note">
          <p role="status">{{ t("validation.evidenceView.definitionError") }}</p>
          <Button type="button" size="sm" variant="outline" @click="metricQuery.refetch()">{{
            t("validation.evidenceView.retryDefinition")
          }}</Button>
        </div>
        <p v-else-if="!metric" class="quality-evidence-note">
          {{ t("validation.evidenceView.definitionUnavailable") }}
        </p>
        <template v-else>
          <p v-if="staleDefinition" class="quality-evidence-note">
            {{
              t("validation.evidenceView.revised", {
                run: check.last_metric_revision,
                current: metric.revision,
              })
            }}
          </p>
          <p v-if="!tables.length" class="quality-evidence-note">
            {{ t("validation.evidenceView.noSources") }}
          </p>
          <template v-else>
            <div v-if="catalog.isError.value" class="quality-evidence-note">
              <p role="status">
                {{
                  t(
                    catalogDenied
                      ? "validation.evidenceView.tableUnavailable"
                      : "validation.evidenceView.tableError",
                  )
                }}
              </p>
              <Button
                v-if="!catalogDenied"
                type="button"
                size="sm"
                variant="outline"
                @click="catalog.refetch()"
                >{{ t("validation.evidenceView.retryTables") }}</Button
              >
            </div>
            <ul class="quality-source-list" :aria-label="t('validation.evidenceView.sources')">
              <li v-for="table in tables" :key="JSON.stringify([table.schema, table.name])">
                <div class="quality-source-header">
                  <Database class="size-4 shrink-0 text-muted-foreground" aria-hidden="true" />
                  <code class="quality-source-name">{{ table.label }}</code>
                  <span v-if="table.fact" class="quality-source-fact">{{
                    t("validation.evidenceView.fact")
                  }}</span>
                </div>
                <ul v-if="table.fields.length" class="quality-source-fields">
                  <li v-for="(field, n) in table.fields" :key="n">
                    <code>{{ field.name }}</code>
                    <span class="text-muted-foreground">{{
                      field.dimension
                        ? t("validation.evidenceView.dimension", { name: field.dimension })
                        : t(`validation.evidenceView.fields.${field.use}`)
                    }}</span>
                  </li>
                </ul>
                <p v-else class="text-xs text-muted-foreground">
                  {{ t("validation.evidenceView.noFields") }}
                </p>
                <Button v-if="table.target" size="sm" variant="ghost" as-child>
                  <RouterLink
                    :to="table.target"
                    :aria-label="t('validation.evidenceView.openTableNamed', { name: table.label })"
                  >
                    {{ t("validation.evidenceView.openTable")
                    }}<ArrowUpRight class="size-4" aria-hidden="true" />
                  </RouterLink>
                </Button>
                <p
                  v-else-if="catalog.isSuccess.value && !catalog.isFetching.value"
                  class="text-xs text-muted-foreground"
                >
                  {{ t("validation.evidenceView.tableUnmatched") }}
                </p>
              </li>
            </ul>
          </template>
          <Button v-if="metricLink" size="sm" variant="outline" as-child>
            <RouterLink :to="metricLink">{{ t("validation.evidenceView.openMetric") }}</RouterLink>
          </Button>
        </template>
      </div>
    </PageSection>
  </div>
</template>

<style scoped>
.quality-result {
  display: grid;
  gap: 10px;
  min-width: 0;
  justify-items: start;
}
.quality-result-summary {
  font-size: var(--font-size-support);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.quality-sample-scroll,
.quality-source-list,
.quality-evidence-json {
  width: 100%;
  min-width: 0;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-panel);
}
.quality-sample-scroll,
.quality-source-list {
  background: var(--surface-default);
  box-shadow: var(--shadow-card);
}
.quality-sample-scroll {
  overflow: auto;
}
.quality-sample {
  width: 100%;
  font-size: var(--font-size-support);
  text-align: start;
}
.quality-sample :is(th, td) {
  min-width: 90px;
  max-width: 230px;
  padding: 7px 12px;
  border-block-end: 1px solid var(--stroke-default);
  text-align: start;
  vertical-align: top;
  overflow-wrap: anywhere;
}
.quality-sample th {
  background: var(--surface-subtle);
  color: var(--ink-secondary);
  font-weight: 600;
}
.quality-sample tbody tr:last-child td {
  border-block-end: 0;
}
.quality-evidence-note {
  display: grid;
  justify-items: start;
  gap: 8px;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}
.quality-result details {
  width: 100%;
  min-width: 0;
}
.quality-evidence-json {
  margin-block-start: 8px;
  padding: 10px 12px;
  font-family: var(--font-mono);
  font-size: var(--font-size-support);
  color: var(--ink-primary);
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  background: var(--surface-subtle);
}
.quality-field-tags,
.quality-source-header,
.quality-source-fields li {
  display: flex;
  min-width: 0;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 6px 10px;
  font-size: var(--font-size-support);
}
.quality-field-tags code {
  padding: 4px 8px;
  border-radius: var(--radius-panel);
  background: var(--surface-subtle);
  overflow-wrap: anywhere;
}
.quality-source-list > li {
  display: grid;
  gap: 6px;
  justify-items: start;
  min-width: 0;
  padding: 10px 12px;
}
.quality-source-list > li + li {
  border-block-start: 1px solid var(--stroke-default);
}
.quality-source-name,
.quality-source-fields code {
  overflow-wrap: anywhere;
}
.quality-source-fact {
  padding: 1px 7px;
  border: 0;
  border-radius: 6px;
  background: var(--surface-subtle);
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  font-weight: 400;
}
.quality-source-fields li {
  padding-block: 2px;
}
</style>
