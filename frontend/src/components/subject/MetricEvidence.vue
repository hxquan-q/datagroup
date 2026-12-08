<script setup lang="ts">
import { computed, toDisplayString } from "vue";
import { useI18n } from "vue-i18n";
import { useRoute } from "vue-router";
import { Button } from "~/components/ui/button";
import type { MetricVO } from "~/api/metric";
import type { PublishIssue, ValidationCaseVO } from "~/api/validation-case";
import type { StatusTone } from "~/components/common/StatusBadge.vue";
import { formatDateTime } from "~/composables/datetime";
import { subjectIssuePath } from "~/composables/useServiceRelease";
import {
  metricReleaseState,
  useSubjectCheck,
  useSubjectServices,
  useSubjectValidations,
  type SubjectService,
} from "~/composables/useSubjectWorkbench";

const props = defineProps<{ subjectId: string; metric: MetricVO }>();

const METRIC_CODES = [
  "FIRST_PASS_DIALECT_UNSUPPORTED",
  "METRIC_DESCRIPTION_MISSING",
  "INVALID_METRIC_SQL",
];

interface IssueLine {
  key: string;
  text: string;
  blocking: boolean;
  to: string;
}

const { t } = useI18n();
const route = useRoute();
const check = useSubjectCheck(() => props.subjectId);
const validations = useSubjectValidations(() => props.subjectId);
const services = useSubjectServices(() => props.subjectId);

const subjectPath = computed(() => `/subjects/${encodeURIComponent(props.subjectId)}`);
const editorPath = computed(
  () => `${subjectPath.value}/metrics/${encodeURIComponent(props.metric.id)}`,
);

/** Gate issues the server attaches to this metric, split into its definition and its concept mapping. */
const issues = computed(() => {
  const definition: IssueLine[] = [];
  const ontology: IssueLine[] = [];
  const data = check.data.value;
  if (!data) return { definition, ontology };
  const add = (issue: PublishIssue, blocking: boolean, index: number) => {
    if (issue.resource_id !== props.metric.id) return;
    const key = `${issue.code}-${blocking}-${index}`;
    if (issue.code.startsWith("ONTOLOGY_")) {
      ontology.push({
        key,
        text: issue.message,
        blocking,
        to: subjectIssuePath(props.subjectId, issue.code),
      });
    } else {
      definition.push({
        key,
        text: METRIC_CODES.includes(issue.code)
          ? t(`subjectWorkspace.metrics.codes.${issue.code}`)
          : issue.message,
        blocking,
        to: editorPath.value,
      });
    }
  };
  data.blockers.forEach((issue, index) => add(issue, true, index));
  data.warnings.forEach((issue, index) => add(issue, false, index));
  return { definition, ontology };
});

const isRestricted = (item: ValidationCaseVO) => item.last_evidence?.result_redacted === true;

/** A case validated an older revision of this metric than the saved draft. */
const isStale = (item: ValidationCaseVO) => {
  const checked =
    item.metric_id === props.metric.id
      ? item.last_metric_revision
      : item.last_baseline_metric_revision;
  return Boolean(checked && props.metric.revision && checked < props.metric.revision);
};

const evidenceText = (value: unknown) => (value == null ? "—" : toDisplayString(value));

const cases = computed(() =>
  (validations.data.value ?? [])
    .filter(
      (item) =>
        item.enabled !== false &&
        (item.metric_id === props.metric.id || item.baseline_metric_id === props.metric.id),
    )
    .map((item) => {
      const restricted = isRestricted(item);
      const stale = isStale(item);
      const status = item.last_status ?? "";
      const values: string[] = [];
      if (!restricted && item.assertion_type === "METRIC_VALUE") {
        values.push(`${t("validation.expectedValue")} ${item.expected_value ?? "—"}`);
      } else if (!restricted && item.assertion_type === "METRIC_RECONCILIATION") {
        values.push(
          `${t("validation.metricValueAssertion")} ${evidenceText(item.last_evidence?.metric_value)}`,
          `${t("validation.baselineValue")} ${evidenceText(item.last_evidence?.baseline_value)}`,
        );
      }
      if (item.last_run_at) {
        values.push(`${t("validation.lastRunAt")} ${formatDateTime(item.last_run_at)}`);
      }
      let label: string;
      if (restricted) label = t("validation.resultRestricted");
      else if (["PASS", "FAIL", "ERROR"].includes(status)) {
        label = t(`subjectWorkspace.metrics.caseStatus.${status}`);
      } else label = t("validation.notRun");
      return {
        item,
        // Mirrors the publish gate: an enabled case blocks until it passes against the saved metric.
        blocking: status !== "PASS" || stale,
        label: stale ? `${label} · ${t("validation.stale")}` : label,
        values,
        message: !restricted && status !== "PASS" ? item.last_message : undefined,
      };
    }),
);

const casePath = (item: ValidationCaseVO) => ({
  path: `${subjectPath.value}/validation/${encodeURIComponent(item.id)}`,
  query: route.query,
});

const rows = computed(() => [
  { key: "definition", lines: issues.value.definition },
  { key: "ontology", lines: issues.value.ontology },
]);

const badge = (blockers: number, warnings: number): { tone: StatusTone; text: string } => {
  if (blockers)
    return { tone: "danger", text: t("mcpService.release.blockers", { count: blockers }) };
  if (warnings)
    return { tone: "warning", text: t("mcpService.release.warnings", { count: warnings }) };
  return { tone: "neutral", text: t("subjectWorkspace.metrics.noReportedIssues") };
};

const rowBadge = (lines: { blocking: boolean }[]) =>
  badge(
    lines.filter((line) => line.blocking).length,
    lines.filter((line) => !line.blocking).length,
  );

const caseBadge = computed(() =>
  cases.value.length
    ? badge(cases.value.filter((entry) => entry.blocking).length, 0)
    : { tone: "neutral" as StatusTone, text: t("subjectWorkspace.metrics.noCases") },
);

const totalBadge = computed(() => {
  const lines = [...issues.value.definition, ...issues.value.ontology, ...cases.value];
  return rowBadge(lines);
});

const loaded = computed(() => check.data.value && validations.data.value);

const checkFailed = computed(() => check.isError.value || validations.isError.value);
function retryEvidence() {
  void Promise.all([check.refetch(), validations.refetch()]);
}
const releaseText = (entry: SubjectService) => {
  const state = metricReleaseState(props.metric.code, entry);
  if (entry.service.status === "DISABLED") return t("mcpService.status.disabled");
  return state.kind === "live"
    ? t("subjectWorkspace.metrics.release.live", { version: state.version })
    : t(`subjectWorkspace.metrics.release.${state.kind}`);
};
</script>

<template>
  <div class="evidence-column">
    <WorkSurface :title="metric.name" :description="t('subjectWorkspace.metrics.checkSubtitle')">
      <template #actions>
        <StatusBadge v-if="loaded && !checkFailed" :tone="totalBadge.tone">{{
          totalBadge.text
        }}</StatusBadge>
      </template>

      <div v-if="checkFailed" class="grid justify-items-start gap-2" role="status">
        <p class="surface-empty">{{ t("mcpService.release.checkFailed") }}</p>
        <Button type="button" size="sm" variant="outline" @click="retryEvidence">{{
          t("subjectWorkspace.metrics.retry")
        }}</Button>
      </div>
      <div v-else-if="!loaded" v-loading="true" class="surface-placeholder" />
      <ul v-else class="check-list">
        <li v-for="row in rows" :key="row.key" class="check-row">
          <div class="check-row-head">
            <span>{{ t(`subjectWorkspace.metrics.rows.${row.key}`) }}</span>
            <StatusBadge :tone="rowBadge(row.lines).tone">{{
              rowBadge(row.lines).text
            }}</StatusBadge>
          </div>
          <ul v-if="row.lines.length" class="check-lines">
            <li v-for="line in row.lines" :key="line.key">
              <span :class="{ 'is-blocking': line.blocking }">{{ line.text }}</span>
              <RouterLink :to="{ path: line.to, query: route.query }" class="check-fix">
                {{ t("mcpService.release.fix") }}
              </RouterLink>
            </li>
          </ul>
        </li>
        <li class="check-row">
          <div class="check-row-head">
            <span>{{ t("subjectWorkspace.metrics.rows.validation") }}</span>
            <StatusBadge :tone="caseBadge.tone">{{ caseBadge.text }}</StatusBadge>
          </div>
          <ul v-if="cases.length" class="check-lines">
            <li v-for="entry in cases" :key="entry.item.id" class="case-line">
              <div class="case-line-head">
                <RouterLink :to="casePath(entry.item)" class="case-name" :title="entry.item.name">
                  {{ entry.item.name }}
                </RouterLink>
                <span :class="{ 'is-blocking': entry.blocking }">{{ entry.label }}</span>
              </div>
              <span v-if="entry.values.length" class="case-values">
                {{ entry.values.join(" · ") }}
              </span>
              <span v-if="entry.message" class="case-message" :title="entry.message">
                {{ entry.message }}
              </span>
            </li>
          </ul>
        </li>
      </ul>

      <RouterLink
        :to="{ path: `${subjectPath}/validation`, query: route.query }"
        class="surface-link"
      >
        {{ t("subjectWorkspace.metrics.viewValidation") }}
      </RouterLink>
    </WorkSurface>

    <WorkSurface :title="t('subjectWorkspace.metrics.servicesTitle')">
      <div v-if="services.isPending.value" v-loading="true" class="surface-placeholder" />
      <div v-else-if="services.isError.value" class="grid justify-items-start gap-2" role="status">
        <p class="surface-empty">{{ t("common.loadFailed") }}</p>
        <Button type="button" size="sm" variant="outline" @click="services.refetch()">{{
          t("subjectWorkspace.metrics.retry")
        }}</Button>
      </div>
      <ul v-else-if="services.data.value?.length" class="service-list">
        <li v-for="entry in services.data.value" :key="entry.service.id">
          <RouterLink
            :to="`/mcp-services/${encodeURIComponent(entry.service.id)}`"
            :title="entry.service.name"
          >
            {{ entry.service.name }}
          </RouterLink>
          <span>{{ releaseText(entry) }}</span>
        </li>
      </ul>
      <p v-else class="surface-empty">{{ t("subjectWorkspace.metrics.servicesEmpty") }}</p>
    </WorkSurface>
  </div>
</template>

<style scoped>
.evidence-column {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 16px;
}

.case-line {
  flex-direction: column;
  align-items: stretch;
  gap: 2px;
}

.case-line-head {
  display: flex;
  min-width: 0;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
}

.case-name {
  min-width: 0;
  overflow: hidden;
  color: var(--ink-primary);
  text-decoration: none;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.case-name:hover {
  color: var(--brand-link);
  text-decoration: underline;
}

.case-line-head > span {
  flex: none;
}

.case-values {
  font-variant-numeric: tabular-nums;
}

.case-message {
  overflow: hidden;
  color: var(--ink-muted);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.service-list {
  display: flex;
  flex-direction: column;
  margin: 0;
  padding: 0;
  list-style: none;
}

.service-list li {
  display: flex;
  min-height: 40px;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  font-size: var(--font-size-body);
}

.service-list li + li {
  border-top: 1px solid var(--stroke-default);
}

.service-list a {
  min-width: 0;
  overflow: hidden;
  color: var(--brand-link);
  text-decoration: none;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.service-list a:hover {
  text-decoration: underline;
}

.service-list span {
  flex: none;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}
</style>
