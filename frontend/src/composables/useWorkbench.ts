import { computed } from "vue";
import { useQuery, useQueryClient } from "@tanstack/vue-query";
import { getDashboardOverview } from "~/api/dashboard";
import { listDataSources, type DatasourceVO } from "~/api/datasource";
import {
  getMcpServiceDiff,
  getMcpServiceSnapshots,
  listMcpServices,
  type McpServiceDiffVO,
  type McpServiceSnapshotVO,
  type McpServiceVO,
} from "~/api/mcp-service";
import { getMcpUsageStats, listMcpInvocationLogs } from "~/api/mcp-usage";
import { listMetadataSyncLogs, type MetadataSyncLogVO } from "~/api/metadata-sync";
import { workbenchKeys } from "~/api/query-keys";
import { listSubjects, type SubjectVO } from "~/api/subject";
import { getSubjectPublishCheck, type PublishCheck } from "~/api/validation-case";
import { countDraftChanges } from "~/composables/useSubjectWorkbench";

/** Objects read per collection; the backend caps a page at 100. */
export const WORKBENCH_LIMIT = 20;
/** Rows of the service runtime card. */
const RUNTIME_ROWS = 5;

export type AttentionTone = "danger" | "warning" | "neutral";

export type AttentionKind =
  | "setupDatasource"
  | "setupSubject"
  | "setupService"
  | "syncFailed"
  | "syncPartial"
  | "validationFailed"
  | "validationNotRun"
  | "validationStale"
  | "publishBlocked"
  | "serviceUnpublished"
  | "serviceDraft";

export interface AttentionItem {
  key: string;
  kind: AttentionKind;
  tone: AttentionTone;
  name?: string;
  count?: number;
  version?: number;
  to: string;
  createdBy?: string | null;
}

export interface ServiceState {
  service: McpServiceVO;
  diff: McpServiceDiffVO | null;
  latest: McpServiceSnapshotVO | null;
}

export interface ServiceRuntime {
  service: McpServiceVO;
  todayCalls: number;
  todayFailures: number;
  lastCallAt: string | null;
}

export interface SyncState {
  datasource: DatasourceVO;
  log: MetadataSyncLogVO | null;
}

export interface SubjectCheck {
  subject: SubjectVO;
  check: PublishCheck;
}

const TONE_ORDER: Record<AttentionTone, number> = { danger: 0, warning: 1, neutral: 2 };

/** Severity order of attention kinds, following the AttentionKind declaration order. */
const KIND_ORDER: Record<AttentionKind, number> = {
  setupDatasource: 0,
  setupSubject: 1,
  setupService: 2,
  syncFailed: 3,
  syncPartial: 4,
  validationFailed: 5,
  validationNotRun: 6,
  validationStale: 7,
  publishBlocked: 8,
  serviceUnpublished: 9,
  serviceDraft: 10,
};

const subjectPath = (id: string, tab = "") =>
  `/subjects/${encodeURIComponent(id)}${tab ? `/${tab}` : ""}`;
const servicePath = (id: string, tab = "") =>
  `/mcp-services/${encodeURIComponent(id)}${tab ? `/${tab}` : ""}`;

export function buildAttentionItems(input: {
  counts: { datasources: number; subjects: number; services: number } | null;
  syncStates: SyncState[];
  subjectChecks: SubjectCheck[];
  serviceStates: ServiceState[];
}): AttentionItem[] {
  const items: AttentionItem[] = [];
  const { counts } = input;
  if (counts?.datasources === 0) {
    items.push({ key: "setup-ds", kind: "setupDatasource", tone: "neutral", to: "/datasources" });
  }
  if (counts && counts.datasources > 0 && counts.subjects === 0) {
    items.push({ key: "setupSubject", kind: "setupSubject", tone: "neutral", to: "/subjects" });
  }
  if (counts && counts.subjects > 0 && counts.services === 0) {
    items.push({ key: "setup-svc", kind: "setupService", tone: "neutral", to: "/mcp-services" });
  }

  for (const { datasource, log } of input.syncStates) {
    if (log?.status !== "FAILED" && log?.status !== "PARTIAL") continue;
    items.push({
      key: `sync-${datasource.id}`,
      kind: log.status === "FAILED" ? "syncFailed" : "syncPartial",
      tone: log.status === "FAILED" ? "danger" : "warning",
      name: datasource.name,
      // Opens the table page with its sync log drawer showing.
      to: `/datasources/${encodeURIComponent(datasource.id)}/tables?syncLog=1`,
      createdBy: datasource.created_by,
    });
  }

  for (const { subject, check } of input.subjectChecks) {
    const base = { name: subject.name, createdBy: subject.created_by, tone: "warning" as const };
    const count = (code: string) => check.blockers.filter((issue) => issue.code === code).length;
    const failed = count("VALIDATION_FAILED");
    const notRun = count("VALIDATION_NOT_RUN");
    const stale = count("VALIDATION_STALE");
    const other = check.blockers.length - failed - notRun - stale;
    if (failed > 0) {
      items.push({
        ...base,
        key: `validation-${subject.id}`,
        kind: "validationFailed",
        count: failed,
        to: subjectPath(subject.id, "validation"),
      });
    }
    if (notRun > 0) {
      items.push({
        ...base,
        key: `not-run-${subject.id}`,
        kind: "validationNotRun",
        count: notRun,
        to: subjectPath(subject.id, "validation"),
      });
    }
    if (stale > 0) {
      items.push({
        ...base,
        key: `stale-${subject.id}`,
        kind: "validationStale",
        count: stale,
        to: subjectPath(subject.id, "validation"),
      });
    }
    if (other > 0) {
      items.push({
        ...base,
        key: `blocked-${subject.id}`,
        kind: "publishBlocked",
        count: other,
        to: subjectPath(subject.id, "impact"),
      });
    }
  }

  for (const { service, diff } of input.serviceStates) {
    const base = { name: service.name, createdBy: service.created_by, tone: "neutral" as const };
    if (!service.active_version_number) {
      items.push({
        ...base,
        key: `unpublished-${service.id}`,
        kind: "serviceUnpublished",
        to: servicePath(service.id, "version"),
      });
    } else if (diff?.has_changes && service.status !== "DISABLED") {
      items.push({
        ...base,
        key: `draft-${service.id}`,
        kind: "serviceDraft",
        count: countDraftChanges(diff),
        version: service.active_version_number,
        to: servicePath(service.id, "version"),
      });
    }
  }

  return items.sort(
    (a, b) =>
      TONE_ORDER[a.tone] - TONE_ORDER[b.tone] ||
      KIND_ORDER[a.kind] - KIND_ORDER[b.kind] ||
      (b.count ?? 0) - (a.count ?? 0),
  );
}

/**
 * Waits for one request per object. Objects whose request failed are left out and counted, so
 * one broken object (such as a subject whose metric points at a deleted datasource) cannot
 * empty a whole card.
 */
async function settle<T>(requests: Promise<T>[]) {
  const results = await Promise.allSettled(requests);
  const values = results.flatMap((result) => (result.status === "fulfilled" ? [result.value] : []));
  return { values, failed: results.length - values.length };
}

async function loadServiceState(service: McpServiceVO, signal: AbortSignal): Promise<ServiceState> {
  if (!service.active_version_number) return { service, diff: null, latest: null };
  const [diff, snapshots] = await Promise.all([
    getMcpServiceDiff(service.id, signal),
    getMcpServiceSnapshots(service.id, signal),
  ]);
  const latest = snapshots.reduce<McpServiceSnapshotVO | null>(
    (best, item) => (!best || item.version_number > best.version_number ? item : best),
    null,
  );
  return { service, diff, latest };
}

/** Today's calls of the released services, busiest first, limited to the rows the card shows. */
async function loadServiceRuntime(services: McpServiceVO[], signal: AbortSignal) {
  const stats = await settle(
    services.map(async (service) => {
      const usage = await getMcpUsageStats(service.id, 1, signal);
      return {
        service,
        todayCalls: usage.today_calls,
        todayFailures: usage.daily_trend.reduce((sum, day) => sum + day.failed_calls, 0),
      };
    }),
  );
  // Only the shown rows need their last call time.
  const busiest = stats.values.sort((a, b) => b.todayCalls - a.todayCalls).slice(0, RUNTIME_ROWS);
  // A failed log request keeps the row, whose calls are known; only its last call time is unknown.
  let logFailures = 0;
  const rows = await Promise.all(
    busiest.map(async (row): Promise<ServiceRuntime> => {
      const logs = await listMcpInvocationLogs(
        row.service.id,
        1,
        1,
        undefined,
        undefined,
        signal,
      ).catch(() => {
        logFailures += 1;
        return null;
      });
      return { ...row, lastCallAt: logs?.data[0]?.created_at ?? null };
    }),
  );
  return { values: rows, failed: stats.failed + logFailures };
}

// Each loader reads its list and the per-object details in one query, so a refresh never
// pairs a new list with details fetched for the previous one.
async function loadServices(signal: AbortSignal) {
  const page = await listMcpServices(1, WORKBENCH_LIMIT, undefined, undefined, signal);
  const released = page.data.filter((service) => service.active_version_number);
  const [states, runtime] = await Promise.all([
    settle(page.data.map((service) => loadServiceState(service, signal))),
    loadServiceRuntime(released, signal),
  ]);
  return {
    states: states.values,
    runtime: runtime.values,
    failedStates: states.failed,
    failedRuntime: runtime.failed,
  };
}

async function loadSyncStates(signal: AbortSignal) {
  const page = await listDataSources(1, WORKBENCH_LIMIT, undefined, signal);
  const states = await settle(
    page.data.map(async (datasource): Promise<SyncState> => {
      const logs = await listMetadataSyncLogs(datasource.id, 1, 1, signal);
      return { datasource, log: logs.data[0] ?? null };
    }),
  );
  return { states: states.values, failed: states.failed };
}

async function loadSubjectChecks(signal: AbortSignal) {
  const page = await listSubjects(1, WORKBENCH_LIMIT, undefined, signal);
  const checks = await settle(
    page.data.map(async (subject): Promise<SubjectCheck> => ({
      subject,
      check: await getSubjectPublishCheck(subject.id, signal),
    })),
  );
  return { checks: checks.values, failed: checks.failed };
}

export function useWorkbench() {
  const queryClient = useQueryClient();

  const overview = useQuery({
    queryKey: workbenchKeys.overview(),
    queryFn: ({ signal }) => getDashboardOverview(1, signal),
  });
  const publishedTotal = useQuery({
    queryKey: workbenchKeys.publishedTotal(),
    queryFn: ({ signal }) =>
      listMcpServices(1, 1, undefined, "PUBLISHED", signal).then((page) => page.total),
  });
  const services = useQuery({
    queryKey: workbenchKeys.services(),
    queryFn: ({ signal }) => loadServices(signal),
  });
  const syncStates = useQuery({
    queryKey: workbenchKeys.datasources(),
    queryFn: ({ signal }) => loadSyncStates(signal),
  });
  const subjectChecks = useQuery({
    queryKey: workbenchKeys.subjects(),
    queryFn: ({ signal }) => loadSubjectChecks(signal),
  });

  const counts = computed(() =>
    overview.data.value
      ? {
          datasources: overview.data.value.data_sources?.total ?? 0,
          subjects: overview.data.value.subjects?.total ?? 0,
          services: overview.data.value.mcp_services?.total ?? 0,
        }
      : null,
  );

  const attention = computed(() =>
    buildAttentionItems({
      counts: counts.value,
      syncStates: syncStates.data.value?.states ?? [],
      subjectChecks: subjectChecks.data.value?.checks ?? [],
      serviceStates: services.data.value?.states ?? [],
    }),
  );
  const attentionQueries = [overview, syncStates, subjectChecks, services];
  const attentionLoading = computed(() => attentionQueries.some((q) => q.isPending.value));
  const attentionFailed = computed(() => attentionQueries.some((q) => q.isError.value));
  /** Objects left out of the attention list because their details failed to load. */
  const attentionSkipped = computed(
    () =>
      (syncStates.data.value?.failed ?? 0) +
      (subjectChecks.data.value?.failed ?? 0) +
      (services.data.value?.failedStates ?? 0),
  );
  const attentionIncomplete = computed(() => attentionFailed.value || attentionSkipped.value > 0);
  /** True when a collection has more objects than the workbench reads, so the checks are partial. */
  const truncated = computed(
    () =>
      !!counts.value &&
      Math.max(counts.value.datasources, counts.value.subjects, counts.value.services) >
        WORKBENCH_LIMIT,
  );

  const releases = computed(() =>
    (services.data.value?.states ?? [])
      .filter((state): state is ServiceState & { latest: McpServiceSnapshotVO } => !!state.latest)
      .sort((a, b) => Date.parse(b.latest.created_at ?? "") - Date.parse(a.latest.created_at ?? ""))
      .slice(0, 5),
  );

  const runtimeRows = computed(() => services.data.value?.runtime ?? []);
  // Only released services send detail requests, so any failure means released services exist
  // and an empty card must say it failed rather than that nothing was released.
  const releasesSkipped = computed(() => services.data.value?.failedStates ?? 0);
  const runtimeSkipped = computed(() => services.data.value?.failedRuntime ?? 0);

  const queries = [overview, publishedTotal, services, syncStates, subjectChecks];
  const updatedAt = computed(() => Math.max(0, ...queries.map((q) => q.dataUpdatedAt.value)));
  const refreshing = computed(() => queries.some((q) => q.isFetching.value));
  const failed = computed(
    () => queries.some((q) => q.isError.value) || attentionSkipped.value + runtimeSkipped.value > 0,
  );

  const refresh = () => queryClient.invalidateQueries({ queryKey: workbenchKeys.all });

  return {
    counts,
    publishedTotal: publishedTotal.data,
    attention,
    attentionLoading,
    attentionFailed,
    attentionIncomplete,
    truncated,
    releases,
    releasesSkipped,
    runtimeRows,
    runtimeSkipped,
    servicesLoading: services.isPending,
    servicesFailed: services.isError,
    updatedAt,
    refreshing,
    failed,
    refresh,
  };
}
