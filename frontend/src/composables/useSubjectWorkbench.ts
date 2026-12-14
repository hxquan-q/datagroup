import { computed, toValue, type MaybeRefOrGetter } from "vue";
import { useQuery } from "@tanstack/vue-query";
import { allPages } from "~/api/http";
import { normalizeError } from "~/api/error";
import { canManageSubject } from "~/api/permission";
import { getDataScope, getMcpServiceDiff, listMcpServices } from "~/api/mcp-service";
import type { McpServiceDiffVO, McpServiceVO } from "~/api/mcp-service";
import { getMetric, listMetrics } from "~/api/metric";
import { listConcepts } from "~/api/ontology";
import { subjectKeys } from "~/api/query-keys";
import { getSubject, getSubjectTables, getTermsBySubject } from "~/api/subject";
import type { PageResponse } from "~/api/types";
import { checkState, type CheckState } from "~/components/subject/validation-workbench-state";
import {
  getSubjectPublishCheck,
  listValidationCases,
  type ValidationCaseVO,
} from "~/api/validation-case";

export function countDraftChanges(diff: McpServiceDiffVO) {
  if (!diff.has_changes) return 0;
  const components = new Set(diff.modified_components);
  const count = (
    key: string,
    changed: boolean | undefined,
    ...changes: (string[] | undefined)[]
  ) => {
    const listed = changes.reduce((total, values) => total + (values?.length ?? 0), 0);
    const changedComponent = components.delete(key);
    return listed || (changed || changedComponent ? 1 : 0);
  };
  const detailed =
    count("BASIC_INFO", diff.basic_info_changed) +
    count("DATA_SCOPE", diff.data_scope_changed) +
    count("TOOLS", diff.tools_changed, diff.added_tools, diff.modified_tools, diff.deleted_tools) +
    count(
      "METRICS",
      diff.metrics_changed,
      diff.added_metrics,
      diff.modified_metrics,
      diff.deleted_metrics,
    ) +
    count(
      "PROMPTS",
      diff.prompts_changed,
      diff.added_prompts,
      diff.modified_prompts,
      diff.deleted_prompts,
    );
  return Math.max(detailed + components.size, 1);
}

/**
 * Counts enabled cases by their check state, as the validation list does: a stale pass is not
 * passed, and a result the viewer may not see counts as neither run nor pending.
 */
export function summarizeValidations(
  cases: Pick<ValidationCaseVO, "enabled" | "last_evidence" | "last_status" | "stale">[],
) {
  const states = cases.filter((item) => item.enabled !== false).map(checkState);
  const count = (state: CheckState) => states.filter((item) => item === state).length;
  const passed = count("PASS");
  const stale = count("STALE");
  const checked = passed + stale + count("FAIL") + count("ERROR");
  return {
    enabled: states.length,
    passed,
    stale,
    checked,
    pending: count("PENDING"),
    rate: checked ? Math.round((passed * 100) / checked) : null,
  };
}

/** One MCP service whose data scope includes the subject, with its draft compared to the live version. */
export interface SubjectService {
  service: McpServiceVO;
  diff: McpServiceDiffVO;
  changes: number;
  /** The current user may publish this service. */
  editable: boolean;
}

async function* pages<T>(fetchPage: (page: number) => Promise<PageResponse<T>>) {
  let page = 1;
  while (true) {
    const result = await fetchPage(page);
    yield result.data;
    if (page >= result.total_pages || !result.data.length) return;
    page += 1;
  }
}

export async function loadSubjectServices(
  subjectId: string,
  signal?: AbortSignal,
): Promise<SubjectService[]> {
  const found: Omit<SubjectService, "editable">[] = [];
  for await (const services of pages((page) =>
    listMcpServices(page, 20, undefined, undefined, signal),
  )) {
    const matches = await Promise.all(
      services.map(async (service) => {
        const scope = await getDataScope(service.id, signal);
        const included = scope.items.some(
          (item) => item.scope_type === "SUBJECT" && item.reference_id === subjectId,
        );
        if (!included) return;
        const diff = await getMcpServiceDiff(service.id, signal);
        return { service, diff, changes: countDraftChanges(diff) };
      }),
    );
    for (const match of matches) if (match) found.push(match);
  }
  if (!found.length) return [];
  const editable = new Set(
    (await allPages((page) => listMcpServices(page, 100, undefined, undefined, signal, true))).map(
      (service) => service.id,
    ),
  );
  return found.map((entry) => ({ ...entry, editable: editable.has(entry.service.id) }));
}

export type MetricReleaseState =
  | { kind: "added" }
  | { kind: "modified" }
  | { kind: "live"; version: number }
  | { kind: "unpublished" };

/**
 * A service snapshot carries every metric of the subjects in its scope, so each metric of the
 * subject is in the service's draft; the diff (by metric code) tells whether the live version has it.
 */
export function metricReleaseState(
  code: string,
  { service, diff }: Pick<SubjectService, "service" | "diff">,
): MetricReleaseState {
  if (diff.added_metrics?.includes(code)) return { kind: "added" };
  if (diff.modified_metrics?.includes(code)) return { kind: "modified" };
  const version = diff.active_version_number ?? service.active_version_number;
  return version ? { kind: "live", version } : { kind: "unpublished" };
}

const subjectIdOf = (subjectId: MaybeRefOrGetter<string>) => computed(() => toValue(subjectId));

export function useSubjectDetail(subjectId: MaybeRefOrGetter<string>) {
  const id = subjectIdOf(subjectId);
  return useQuery({
    queryKey: computed(() => subjectKeys.detail(id.value)),
    queryFn: ({ signal, queryKey: [, subject] }) => getSubject(subject, signal),
    meta: { inlineError: true },
  });
}

/** Reuse the EDIT-gated probe for controls. The mutation still checks authorization. */
export function useSubjectEditAccess(
  subjectId: MaybeRefOrGetter<string>,
  enabled: MaybeRefOrGetter<boolean> = true,
) {
  const id = subjectIdOf(subjectId);
  const query = useQuery({
    queryKey: computed(() => subjectKeys.tableAccess(id.value)),
    enabled: computed(() => toValue(enabled)),
    queryFn: async ({ signal, queryKey: [, subject] }) => {
      try {
        return (await canManageSubject(subject, signal)) ? "editor" : "unknown";
      } catch (error) {
        if (normalizeError(error).status === 403) return "viewer";
        throw error;
      }
    },
    meta: { inlineError: true },
    staleTime: 0,
  });
  const editable = computed(
    () =>
      toValue(enabled) &&
      query.data.value === "editor" &&
      !query.isFetching.value &&
      !query.isError.value,
  );
  return { query, editable };
}

/** Reads each asset total from a one-item page of its list. */
export async function loadSubjectCounts(subjectId: string, signal?: AbortSignal) {
  const [tables, metrics, terms, concepts] = await Promise.all([
    getSubjectTables(subjectId, 1, 1, undefined, signal),
    listMetrics(subjectId, 1, 1, undefined, signal),
    getTermsBySubject(subjectId, 1, 1, undefined, signal),
    listConcepts(subjectId, 1, 1, signal),
  ]);
  return {
    tables: tables.total,
    metrics: metrics.total,
    terms: terms.total,
    concepts: concepts.total,
  };
}

export function useSubjectCounts(
  subjectId: MaybeRefOrGetter<string>,
  enabled: MaybeRefOrGetter<boolean> = true,
) {
  const id = subjectIdOf(subjectId);
  return useQuery({
    queryKey: computed(() => subjectKeys.counts(id.value)),
    enabled: computed(() => toValue(enabled)),
    queryFn: ({ signal }) => loadSubjectCounts(id.value, signal),
  });
}

export function useSubjectValidations(
  subjectId: MaybeRefOrGetter<string>,
  enabled: MaybeRefOrGetter<boolean> = true,
) {
  const id = subjectIdOf(subjectId);
  return useQuery({
    queryKey: computed(() => subjectKeys.validations(id.value)),
    enabled: computed(() => toValue(enabled)),
    queryFn: ({ signal }) => allPages((page) => listValidationCases(id.value, page, 100, signal)),
  });
}

/** The gate reads the saved drafts, so each mount re-checks instead of reusing an earlier result. */
export function useSubjectCheck(subjectId: MaybeRefOrGetter<string>) {
  const id = subjectIdOf(subjectId);
  return useQuery({
    queryKey: computed(() => subjectKeys.check(id.value)),
    queryFn: ({ signal }) => getSubjectPublishCheck(id.value, signal),
    staleTime: 0,
  });
}

/**
 * Loads the selected metric; nothing is fetched while no metric is selected. Switching metrics
 * keeps the previous one of the same subject on screen until the next one loads.
 */
export function useSubjectMetric(
  subjectId: MaybeRefOrGetter<string>,
  metricId: MaybeRefOrGetter<string | undefined>,
) {
  const id = subjectIdOf(subjectId);
  const metric = computed(() => toValue(metricId) ?? "");
  return useQuery({
    queryKey: computed(() => subjectKeys.metric(id.value, metric.value)),
    queryFn: ({ signal }) => getMetric(metric.value, signal),
    enabled: computed(() => Boolean(metric.value)),
    placeholderData: (previous) => (previous?.subject_id === id.value ? previous : undefined),
  });
}

export function useSubjectServices(
  subjectId: MaybeRefOrGetter<string>,
  enabled: MaybeRefOrGetter<boolean> = true,
) {
  const id = subjectIdOf(subjectId);
  return useQuery({
    queryKey: computed(() => subjectKeys.services(id.value)),
    enabled: computed(() => toValue(enabled)),
    queryFn: ({ signal }) => loadSubjectServices(id.value, signal),
  });
}
