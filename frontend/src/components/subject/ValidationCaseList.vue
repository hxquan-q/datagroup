<script setup lang="ts">
import { computed, onBeforeUnmount, ref, toDisplayString, watch } from "vue";
import { useI18n } from "vue-i18n";
import { useRoute, useRouter } from "vue-router";
import { useQuery, useQueryClient } from "@tanstack/vue-query";
import { useElementSize, useMediaQuery } from "@vueuse/core";
import { ElMessage } from "element-plus";
import { ArrowLeft, CircleAlert, Pencil, Play, Plus, RefreshCw } from "@lucide/vue";
import { listMetrics } from "~/api/metric";
import type { ValidationCaseVO } from "~/api/validation-case";
import {
  deleteValidationCase,
  listValidationCases,
  runValidationCase,
} from "~/api/validation-case";
import { allPages } from "~/api/http";
import { normalizeError, resolveErrorMessage } from "~/api/error";
import { subjectKeys } from "~/api/query-keys";
import type { InfoListItem } from "~/components/common/InfoList.vue";
import type { StatusTone } from "~/components/common/StatusBadge.vue";
import CollectionFeedback from "~/components/common/CollectionFeedback.vue";
import ListToolbar from "~/components/common/ListToolbar.vue";
import ListRowActions from "~/components/common/ListRowActions.vue";
import ValidationEvidence from "./ValidationEvidence.vue";
import { editMetricFromCheck } from "./validation-recheck-route";
import { returnToReleaseImpact } from "./subject-preflight-quality";
import { returnToMcpRelease } from "~/components/mcp-service/mcp-release-quality-route";
import { useSubjectEditAccess } from "~/composables/useSubjectWorkbench";
import { Button } from "~/components/ui/button";
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "~/components/ui/select";
import {
  Sheet,
  SheetContent,
  SheetHeader,
  SheetTitle,
  SheetDescription,
} from "~/components/ui/sheet";
import { formatDateTime } from "~/composables/datetime";
import { confirm } from "~/composables/confirm";
import { maxCatalogPage, readSimpleCatalogQuery, simpleCatalogQuery } from "~/utils/catalog-query";
import {
  CHECK_STATUSES,
  checkFilter,
  checkState,
  matchesCheck,
  runnableCheck,
  visibleCheckMessage,
  type CheckFilter,
} from "./validation-workbench-state";

const props = defineProps<{ subjectId: string }>();
const emit = defineEmits<{ refresh: [] }>();
const { t } = useI18n();
const route = useRoute();
const router = useRouter();
const client = useQueryClient();
const root = ref<HTMLElement>();
const { width } = useElementSize(root);
const mobile = useMediaQuery("(width < 768px)");
const list = useQuery({
  queryKey: computed(() => subjectKeys.validations(props.subjectId)),
  queryFn: ({ queryKey: [, subjectId], signal }) =>
    allPages((page) => listValidationCases(subjectId, page, 100, signal)),
  meta: { inlineError: true },
});
const metricsQuery = useQuery({
  queryKey: computed(
    () => [...subjectKeys.subject(props.subjectId), "validation-metrics"] as const,
  ),
  queryFn: ({ queryKey: [, subjectId], signal }) =>
    allPages((page) => listMetrics(subjectId, page, 100, undefined, signal)),
  meta: { inlineError: true },
});
const { query: access, editable } = useSubjectEditAccess(() => props.subjectId);
const backToMcpRelease = computed(() => returnToMcpRelease(props.subjectId, route.query));
const backToImpact = computed(
  () => backToMcpRelease.value ?? returnToReleaseImpact(props.subjectId, route.query),
);
const accessLabel = computed(() => {
  if (access.isPending.value || access.isFetching.value)
    return "subject.linkedTables.checkingAccess";
  if (access.data.value === "viewer" && !access.isError.value)
    return "subject.linkedTables.readOnly";
  return editable.value ? "" : "subject.linkedTables.accessUnknown";
});
const metrics = computed(
  () => new Map((metricsQuery.data.value ?? []).map((metric) => [metric.id, metric])),
);
const checks = computed(() =>
  (list.data.value ?? []).filter((item) => item.subject_id === props.subjectId),
);
const filters = computed(() => ({
  ...readSimpleCatalogQuery({
    q: route.query.case_q ?? null,
    page: route.query.case_page ?? null,
    size: route.query.case_size ?? null,
  }),
  status: checkFilter(route.query.case_status),
}));
const keyword = ref(filters.value.q);
watch(
  () => filters.value.q,
  (q) => (keyword.value = q),
);
const selectedId = computed(() =>
  typeof route.query.case_selected === "string" ? route.query.case_selected : "",
);
const detailCase = computed(() => checks.value.find(({ id }) => id === selectedId.value));
const editMetricLink = computed(() => {
  const row = detailCase.value;
  if (!row || checkState(row) === "RESTRICTED") return;
  const metric = metrics.value.get(row.metric_id);
  if (!metric || metric.subject_id !== props.subjectId || row.subject_id !== props.subjectId)
    return;
  return editMetricFromCheck(props.subjectId, metric.id, row.id, route.query);
});
let opener: HTMLElement | null = null;
const evidenceTitle = ref<HTMLElement>();

let disposed = false;
onBeforeUnmount(() => {
  disposed = true;
});
const runningId = ref("");
const batch = ref<{ done: number; total: number; rejected: number; issues: number }>();
const runProblem = ref("");
const running = computed(() => Boolean(runningId.value || batch.value));
const runnable = computed(() => checks.value.filter(runnableCheck));
const summary = computed(() => {
  let passed = 0,
    issues = 0,
    pending = 0,
    restricted = 0;
  for (const row of checks.value) {
    const state = checkState(row);
    if (state === "PASS") passed++;
    if (state === "PENDING") pending++;
    if (state === "RESTRICTED") restricted++;
    if (matchesCheck(state, "ISSUES")) issues++;
  }
  return { passed, issues, pending, restricted };
});

function metricLabel(metricId?: string) {
  if (!metricId) return "—";
  const metric = metrics.value.get(metricId);
  return metric ? `${metric.name} (${metric.code})` : metricId;
}
function statusLabel(value: CheckFilter) {
  return t(`validation.workbench.filters.${value}`);
}
function resultLabel(row: ValidationCaseVO) {
  return t(`validation.workbench.filters.${checkState(row)}`);
}
function statusTone(row: ValidationCaseVO): StatusTone {
  const state = checkState(row);
  return state === "PASS"
    ? "success"
    : state === "FAIL" || state === "STALE"
      ? "warning"
      : state === "ERROR"
        ? "danger"
        : "neutral";
}
/** The last result predates the saved definitions: flagged stale, or run on an older metric revision. */
function resultOutdated(row: ValidationCaseVO) {
  if (checkState(row) === "RESTRICTED") return false;
  const metric = metrics.value.get(row.metric_id);
  return (
    Boolean(row.stale) ||
    Boolean(
      row.last_metric_revision && metric?.revision && row.last_metric_revision < metric.revision,
    )
  );
}
const filtered = computed(() => {
  const q = filters.value.q.toLowerCase();
  return checks.value.filter(
    (row) =>
      matchesCheck(checkState(row), filters.value.status) &&
      (!q ||
        [row.name, row.question, metricLabel(row.metric_id)].some((item) =>
          item?.toLowerCase().includes(q),
        )),
  );
});
const total = computed(() => filtered.value.length);
const lastPage = computed(() => maxCatalogPage(total.value, filters.value.size));
const page = computed(() => Math.min(lastPage.value, filters.value.page));
const matching = computed(() =>
  filtered.value.slice((page.value - 1) * filters.value.size, page.value * filters.value.size),
);
const stale = computed(() => list.isError.value && list.data.value !== undefined);
const hasFilter = computed(() => Boolean(filters.value.q || filters.value.status !== "ALL"));

function navigate(next: typeof filters.value, replace = false) {
  const { q, page, size } = simpleCatalogQuery(next);
  const location = {
    query: {
      ...route.query,
      case_q: q,
      case_page: page,
      case_size: size,
      case_status: next.status === "ALL" ? undefined : next.status,
    },
  };
  return replace ? router.replace(location) : router.push(location);
}
watch([lastPage, list.isFetching, list.isError], ([limit, fetching, error]) => {
  if (!fetching && !error && list.data.value && filters.value.page > limit) {
    void navigate({ ...filters.value, page: limit }, true);
  }
});
function filterStatus(value: unknown) {
  void navigate({ ...filters.value, status: checkFilter(value), page: 1 });
}
function search() {
  void navigate({ ...filters.value, q: keyword.value.trim(), page: 1 });
}
function clear(all = false) {
  keyword.value = "";
  void navigate({ ...filters.value, q: "", status: all ? "ALL" : filters.value.status, page: 1 });
}
function refresh() {
  void list.refetch();
  void metricsQuery.refetch();
  void access.refetch();
}
function showDetails(row: ValidationCaseVO) {
  opener = document.activeElement instanceof HTMLElement ? document.activeElement : null;
  void router.replace({ query: { ...route.query, case_selected: row.id } });
}
function setOpen(value: boolean) {
  if (!value && selectedId.value)
    void router.replace({ query: { ...route.query, case_selected: undefined } });
}
function openEditor(caseId: string) {
  if (!editable.value) return;
  void router.push({
    path:
      "/subjects/" +
      encodeURIComponent(props.subjectId) +
      "/validation/" +
      encodeURIComponent(caseId),
    query: route.query,
  });
}

async function runCase(row: ValidationCaseVO) {
  if (!editable.value || running.value || !runnableCheck(row)) return;
  runningId.value = row.id;
  runProblem.value = "";
  try {
    const result = await runValidationCase(row.id);
    await recordResult(result);
    emit("refresh");
    ElMessage({
      type:
        statusTone(result) === "danger"
          ? "error"
          : statusTone(result) === "warning"
            ? "warning"
            : "success",
      message: visibleCheckMessage(result, t) || resultLabel(result),
    });
  } catch (error) {
    runProblem.value = resolveErrorMessage(normalizeError(error), t("validation.runFailed"));
  } finally {
    runningId.value = "";
  }
}
async function recordResult(result: ValidationCaseVO) {
  if (result.subject_id !== props.subjectId) return;
  const key = subjectKeys.validations(result.subject_id);
  await client.cancelQueries({ queryKey: key, exact: true });
  client.setQueryData<ValidationCaseVO[]>(key, (rows) =>
    rows?.map((row) => (row.id === result.id ? result : row)),
  );
}
async function runBatch() {
  if (!editable.value || running.value || stale.value || !runnable.value.length) return;
  const items = [...runnable.value];
  runProblem.value = "";
  const progress = { done: 0, total: items.length, rejected: 0, issues: 0 };
  batch.value = { ...progress };
  try {
    for (const row of items) {
      if (disposed) break;
      try {
        const result = await runValidationCase(row.id);
        const state = checkState(result);
        if (state === "FAIL" || state === "ERROR") progress.issues++;
        if (state === "RESTRICTED") progress.rejected++;
        await recordResult(result);
      } catch {
        progress.rejected++;
      } finally {
        progress.done++;
        batch.value = { ...progress };
      }
    }
    if (disposed) return;
    emit("refresh");
    if (progress.rejected || progress.issues) {
      runProblem.value = t("validation.workbench.batchOutcome", progress);
    } else {
      ElMessage.success(t("validation.batchFinished", progress));
    }
  } finally {
    batch.value = undefined;
  }
}
async function remove(row: ValidationCaseVO) {
  if (!editable.value || running.value) return;
  if (
    !(await confirm({
      title: t("validation.workbench.deleteTitle"),
      description: t("validation.deleteConfirm", { name: row.name }),
      tone: "danger",
      confirmText: t("common.delete"),
    }))
  )
    return;
  try {
    await deleteValidationCase(row.id);
    if (selectedId.value === row.id) setOpen(false);
    emit("refresh");
    ElMessage.success(t("validation.deleteSuccess"));
    await list.refetch();
  } catch (error) {
    runProblem.value = resolveErrorMessage(normalizeError(error), t("common.operationFailed"));
  }
}

const detailFacts = computed<InfoListItem[]>(() => {
  const row = detailCase.value;
  if (!row) return [];
  const facts: InfoListItem[] = [
    { key: "status", label: t("validation.status") },
    { key: "metric", label: t("validation.metric"), value: metricLabel(row.metric_id), wrap: true },
    { key: "question", label: t("validation.question"), value: row.question, wrap: true },
  ];
  if (checkState(row) === "RESTRICTED") return facts;
  const make = (key: string, label: string, value: unknown): InfoListItem => ({
    key,
    label: t(label),
    value: value == null ? null : toDisplayString(value),
    wrap: true,
  });
  facts.push(
    make("last-message", "validation.lastMessage", visibleCheckMessage(row, t)),
    make(
      "last-run",
      "validation.lastRunAt",
      row.last_run_at ? formatDateTime(row.last_run_at) : null,
    ),
    make("last-revision", "validation.lastMetricRevision", row.last_metric_revision),
    make(
      "duration",
      "validation.duration",
      row.last_duration_ms == null ? null : row.last_duration_ms + "ms",
    ),
  );
  if (row.assertion_type === "METRIC_VALUE")
    facts.push(make("expected", "validation.expectedValue", row.expected_value));
  if (row.assertion_type === "METRIC_RECONCILIATION") {
    facts.push(
      make("baseline", "validation.baselineMetric", metricLabel(row.baseline_metric_id)),
      make("metric-value", "validation.metricValueAssertion", row.last_evidence?.metric_value),
      make("baseline-value", "validation.baselineValue", row.last_evidence?.baseline_value),
    );
  }
  if (row.assertion_type === "METRIC_VALUE" || row.assertion_type === "METRIC_RECONCILIATION") {
    facts.push(
      make("absolute-tolerance", "validation.absoluteTolerance", row.absolute_tolerance),
      make("relative-tolerance", "validation.relativeTolerance", row.relative_tolerance),
    );
  }
  return facts;
});
</script>

<template>
  <PageSection class="quality-workspace" :title="t('validation.title')">
    <template #actions>
      <Button v-if="editable" type="button" @click="openEditor('new')">
        <Plus :size="16" :stroke-width="1.75" aria-hidden="true" />{{
          t("validation.createButton")
        }}
      </Button>
    </template>
    <div ref="root" class="quality-results min-w-0 space-y-3">
      <dl v-if="!list.isPending.value && (!list.isError.value || stale)" class="quality-summary">
        <div>
          <dt>{{ t("validation.workbench.filters.PASS") }}</dt>
          <dd>{{ summary.passed }}</dd>
        </div>
        <div>
          <dt>{{ t("validation.workbench.filters.ISSUES") }}</dt>
          <dd>{{ summary.issues }}</dd>
        </div>
        <div>
          <dt>{{ t("validation.workbench.filters.PENDING") }}</dt>
          <dd>{{ summary.pending }}</dd>
        </div>
        <div v-if="summary.restricted">
          <dt>{{ t("validation.workbench.filters.RESTRICTED") }}</dt>
          <dd>{{ summary.restricted }}</dd>
        </div>
      </dl>
      <p v-if="batch" role="status" class="text-xs text-muted-foreground">
        {{ t("validation.batchProgress", batch) }}
      </p>
      <div v-if="runProblem" role="alert" class="quality-problem">
        <CircleAlert :size="16" :stroke-width="1.75" aria-hidden="true" />{{ runProblem }}
      </div>

      <DataTableShell
        catalog
        :viewport-label="t('validation.title')"
        :viewport-key="JSON.stringify(filters)"
        :total="total"
        :page="page"
        :page-size="filters.size"
        @page-change="navigate({ ...filters, page: $event })"
        @page-size-change="navigate({ ...filters, size: $event, page: 1 })"
      >
        <template #toolbar>
          <ListToolbar
            v-model="keyword"
            catalog
            :placeholder="t('validation.workbench.search')"
            @search="search"
            @clear="clear()"
          >
            <template #actions>
              <Select :model-value="filters.status" @update:model-value="filterStatus">
                <SelectTrigger class="quality-filter" :aria-label="t('validation.status')"
                  ><SelectValue
                /></SelectTrigger>
                <SelectContent>
                  <SelectItem v-for="status in CHECK_STATUSES" :key="status" :value="status">{{
                    statusLabel(status)
                  }}</SelectItem>
                </SelectContent>
              </Select>
              <Button
                v-if="editable"
                type="button"
                variant="outline"
                :disabled="running || !runnable.length || stale"
                @click="runBatch"
              >
                <Play :size="15" aria-hidden="true" />{{ t("validation.workbench.runEligible") }}
              </Button>
              <Button
                type="button"
                size="icon"
                variant="outline"
                :title="t('common.refresh')"
                :aria-label="t('common.refresh')"
                @click="refresh"
              >
                <RefreshCw :size="16" :stroke-width="1.75" aria-hidden="true" />
              </Button>
            </template>
          </ListToolbar>
        </template>
        <p v-if="accessLabel" role="status" class="px-3 py-2 text-xs text-muted-foreground">
          {{ t(accessLabel) }}
        </p>
        <p v-if="list.isPending.value" role="status" class="p-4 text-sm text-muted-foreground">
          {{ t("common.loading") }}
        </p>
        <CollectionFeedback
          v-else-if="list.isError.value && !stale"
          kind="error"
          :title="t('validation.workbench.loadFailed')"
          :description="t('validation.workbench.loadHint')"
        >
          <Button type="button" variant="outline" @click="refresh">{{
            t("validation.workbench.retry")
          }}</Button>
        </CollectionFeedback>
        <template v-else>
          <div v-if="stale" class="quality-problem" role="status">
            {{ t("validation.workbench.staleResults") }}
            <Button type="button" variant="outline" size="sm" @click="list.refetch()">{{
              t("validation.workbench.retry")
            }}</Button>
          </div>
          <CollectionFeedback
            v-if="!matching.length"
            :kind="hasFilter ? 'filtered' : 'empty'"
            :title="t(hasFilter ? 'common.noSearchResults' : 'validation.emptyList')"
            :description="
              t(hasFilter ? 'validation.workbench.filterHint' : 'validation.workbench.emptyHint')
            "
          >
            <Button v-if="hasFilter" type="button" variant="outline" @click="clear(true)">{{
              t("validation.workbench.clearFilters")
            }}</Button>
          </CollectionFeedback>
          <ul v-else-if="mobile" class="quality-rows" :aria-label="t('validation.title')">
            <li v-for="row in matching" :key="row.id">
              <div class="quality-row-title">
                <ListIdentityCell :label="row.name" @open="showDetails(row)" />
                <StatusBadge :tone="statusTone(row)">{{ resultLabel(row) }}</StatusBadge>
              </div>
              <ListCellText
                class="text-xs text-muted-foreground"
                :value="metricLabel(row.metric_id)"
              />
              <p v-if="visibleCheckMessage(row, t)" class="quality-row-message">
                {{ visibleCheckMessage(row, t) }}
              </p>
              <Button type="button" size="sm" variant="outline" @click="showDetails(row)">{{
                t("validation.detail")
              }}</Button>
            </li>
          </ul>
          <el-table v-else :data="matching" row-key="id" class="console-list-table w-full">
            <!-- @vue-generic {ValidationCaseVO} -->
            <el-table-column :label="t('common.name')" min-width="174">
              <template #default="{ row }"
                ><ListIdentityCell :label="row.name" @open="showDetails(row)"
              /></template>
            </el-table-column>
            <!-- @vue-generic {ValidationCaseVO} -->
            <el-table-column :label="t('validation.metric')" min-width="134">
              <template #default="{ row }"
                ><ListCellText :value="metricLabel(row.metric_id)"
              /></template>
            </el-table-column>
            <!-- @vue-generic {ValidationCaseVO} -->
            <el-table-column :label="t('validation.status')" min-width="120">
              <template #default="{ row }">
                <StatusBadge :tone="statusTone(row)">{{ resultLabel(row) }}</StatusBadge>
              </template>
            </el-table-column>
            <!-- @vue-generic {ValidationCaseVO} -->
            <el-table-column
              v-if="width >= 740"
              :label="t('validation.lastMessage')"
              min-width="180"
            >
              <template #default="{ row }"
                ><ListCellText :value="visibleCheckMessage(row, t)"
              /></template>
            </el-table-column>
            <!-- @vue-generic {ValidationCaseVO} -->
            <el-table-column v-if="width >= 900" :label="t('validation.lastRunAt')" min-width="150">
              <template #default="{ row }">{{
                checkState(row) !== "RESTRICTED" && row.last_run_at
                  ? formatDateTime(row.last_run_at)
                  : "—"
              }}</template>
            </el-table-column>
            <!-- @vue-generic {ValidationCaseVO} -->
            <el-table-column :label="t('common.actions')" min-width="110" align="right">
              <template #default="{ row }">
                <ListRowActions
                  :actions="[
                    { label: t('validation.detail'), run: () => showDetails(row), inline: true },
                    ...(editable
                      ? [
                          {
                            label: t('validation.run'),
                            run: () => runCase(row),
                            disabled: running || !runnableCheck(row),
                            loading: runningId === row.id,
                          },
                          {
                            label: t('common.edit'),
                            run: () => openEditor(row.id),
                            disabled: checkState(row) === 'RESTRICTED',
                          },
                          {
                            label: t('common.delete'),
                            run: () => remove(row),
                            danger: true,
                            disabled: running,
                          },
                        ]
                      : []),
                  ]"
                />
              </template>
            </el-table-column>
          </el-table>
        </template>
      </DataTableShell>

      <Sheet :open="Boolean(detailCase)" @update:open="setOpen">
        <SheetContent
          class="w-full max-w-[640px] overflow-y-auto p-4 sm:max-w-[640px] sm:p-6"
          @open-auto-focus="
            (event) => {
              if (evidenceTitle) {
                event.preventDefault();
                evidenceTitle.focus({ preventScroll: true });
              }
            }
          "
          @close-auto-focus="
            (event) => {
              if (opener?.isConnected) {
                event.preventDefault();
                opener.focus();
              }
            }
          "
        >
          <template v-if="detailCase">
            <SheetHeader class="pr-8">
              <SheetTitle
                ><span ref="evidenceTitle" tabindex="-1">{{ detailCase.name }}</span></SheetTitle
              >
              <SheetDescription>{{ t("validation.workbench.detailHint") }}</SheetDescription>
            </SheetHeader>
            <div v-if="editable" class="flex flex-wrap items-center gap-2">
              <Button
                type="button"
                :disabled="running || !runnableCheck(detailCase)"
                :aria-busy="runningId === detailCase.id || undefined"
                @click="runCase(detailCase)"
              >
                <RefreshCw
                  v-if="runningId === detailCase.id"
                  class="size-4 animate-spin"
                  aria-hidden="true"
                />
                <Play v-else class="size-4" aria-hidden="true" />
                {{ t(detailCase.last_run_at ? "validation.recheck.runAgain" : "validation.run") }}
              </Button>
              <Button v-if="editMetricLink && !running" variant="outline" as-child>
                <RouterLink :to="editMetricLink">
                  <Pencil class="size-4" aria-hidden="true" />{{
                    t("validation.recheck.editMetric")
                  }}
                </RouterLink>
              </Button>
              <Button
                v-if="checkState(detailCase) !== 'RESTRICTED'"
                type="button"
                variant="outline"
                :disabled="running"
                @click="openEditor(detailCase.id)"
                >{{ t("validation.recheck.editCheck") }}</Button
              >
            </div>
            <Button
              v-if="backToImpact && !running"
              size="sm"
              variant="ghost"
              class="justify-self-start"
              as-child
            >
              <RouterLink :to="backToImpact">
                <ArrowLeft class="size-4" aria-hidden="true" />
                {{
                  t(
                    backToMcpRelease
                      ? "mcpService.release.workbench.backToService"
                      : "subjectWorkspace.impact.preflight.back",
                  )
                }}
              </RouterLink>
            </Button>
            <p v-if="runProblem" class="text-sm text-destructive" role="alert">{{ runProblem }}</p>
            <div v-if="resultOutdated(detailCase)" class="quality-problem" role="status">
              <CircleAlert class="size-4" aria-hidden="true" />
              <p>
                {{
                  t(
                    editable && runnableCheck(detailCase)
                      ? "validation.recheck.changed"
                      : "validation.recheck.outdated",
                  )
                }}
              </p>
            </div>
            <InfoList :items="detailFacts">
              <template #status
                ><StatusBadge :tone="statusTone(detailCase)">{{
                  resultLabel(detailCase)
                }}</StatusBadge></template
              >
            </InfoList>
            <ValidationEvidence
              v-if="checkState(detailCase) !== 'RESTRICTED'"
              :key="detailCase.id"
              :check="detailCase"
            />
            <details
              v-if="
                checkState(detailCase) !== 'RESTRICTED' &&
                detailCase.arguments &&
                Object.keys(detailCase.arguments).length
              "
            >
              <summary class="cursor-pointer text-sm">{{ t("validation.argumentsJson") }}</summary>
              <pre class="quality-json">{{ JSON.stringify(detailCase.arguments, null, 2) }}</pre>
            </details>
            <div v-if="editable" class="border-t pt-3">
              <Button
                type="button"
                variant="ghost"
                size="sm"
                class="text-destructive"
                :disabled="running"
                @click="remove(detailCase)"
                >{{ t("common.delete") }}</Button
              >
            </div>
          </template>
        </SheetContent>
      </Sheet>
    </div>
  </PageSection>
</template>

<style scoped>
@media (width >= 768px) and (height >= 30rem) {
  .quality-workspace,
  .quality-results {
    display: flex;
    flex: 1 1 0;
    min-block-size: 0;
    flex-direction: column;
  }
  .quality-results > .data-table-shell {
    min-block-size: 10rem;
  }
}
.quality-workspace :deep(.page-section-header) {
  flex-wrap: wrap;
}
.quality-summary {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 24px;
  padding: 10px 14px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-default);
  box-shadow: var(--shadow-card);
}
.quality-summary div {
  display: flex;
  align-items: baseline;
  gap: 8px;
}
.quality-summary dt {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}
.quality-summary dd {
  color: var(--ink-heading);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.quality-filter {
  min-width: 110px;
}
.quality-problem {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  padding: 8px 12px;
  border: 1px solid var(--stroke-default);
  border-inline-start: 3px solid var(--status-warning-dot);
  border-radius: var(--radius-control);
  color: var(--ink-primary);
  background: var(--surface-subtle);
  font-size: var(--font-size-support);
}
.quality-problem svg {
  color: var(--status-warning);
  flex: none;
}
.quality-rows > li {
  padding: 12px;
  display: grid;
  gap: 6px;
  justify-items: start;
  min-width: 0;
}
.quality-rows > li + li {
  border-block-start: 1px solid var(--stroke-default);
}
.quality-row-title {
  display: flex;
  width: 100%;
  min-width: 0;
  justify-content: space-between;
  gap: 8px;
  align-items: start;
}
.quality-row-title :deep(.identity-cell) {
  flex: 1 1 auto;
}
.quality-row-message {
  font-size: var(--font-size-support);
  color: var(--ink-secondary);
  overflow-wrap: anywhere;
}
.quality-json {
  max-height: 320px;
  overflow: auto;
  margin-block-start: 8px;
  padding: 12px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
  color: var(--ink-primary);
  font-family: var(--font-mono);
  font-size: var(--font-size-support);
}
@media (width<768px) {
  .quality-rows button {
    min-height: 40px;
  }
}
</style>
