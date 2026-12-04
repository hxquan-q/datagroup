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

export type AttentionTone = "danger" | "warning" | "neutral";

export type AttentionKind =
  | "setupDatasource"
  | "setupSubject"
  | "setupService"
  | "syncFailed"
  | "syncPartial"
  | "validationFailed"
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
      to: `/datasources/${encodeURIComponent(datasource.id)}/tables`,
      createdBy: datasource.created_by,
    });
  }

  for (const { subject, check } of input.subjectChecks) {
    const base = { name: subject.name, createdBy: subject.created_by, tone: "warning" as const };
    // The gate reports a stale validation both as a VALIDATION_FAILED blocker and a VALIDATION_STALE warning.
    const stale = check.warnings.filter((issue) => issue.code === "VALIDATION_STALE").length;
    const failed =
      check.blockers.filter((issue) => issue.code === "VALIDATION_FAILED").length - stale;
    const other = check.blockers.filter((issue) => issue.code !== "VALIDATION_FAILED").length;
    if (failed > 0) {
      items.push({
        ...base,
        key: `validation-${subject.id}`,
        kind: "validationFailed",
        count: failed,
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
    } else if (diff?.has_changes) {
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

  return items.sort((a, b) => TONE_ORDER[a.tone] - TONE_ORDER[b.tone]);
}

async function loadServiceState(service: McpServiceVO, signal: AbortSignal) {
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

async function loadServiceRuntime(service: McpServiceVO, signal: AbortSignal) {
  const [stats, logs] = await Promise.all([
    getMcpUsageStats(service.id, 1, signal),
    listMcpInvocationLogs(service.id, 1, 1, undefined, undefined, signal),
  ]);
  return {
    service,
    todayCalls: stats.today_calls,
    todayFailures: stats.daily_trend.reduce((sum, day) => sum + day.failed_calls, 0),
    lastCallAt: logs.data[0]?.created_at ?? null,
  };
}

// Each loader reads its list and the per-object details in one query, so a refresh never
// pairs a new list with details fetched for the previous one.
async function loadServices(signal: AbortSignal) {
  const page = await listMcpServices(1, WORKBENCH_LIMIT, undefined, undefined, signal);
  const published = page.data.filter((service) => service.active_version_number);
  const [states, runtime] = await Promise.all([
    Promise.all(
      page.data.map((service): Promise<ServiceState> => loadServiceState(service, signal)),
    ),
    Promise.all(
      published.map((service): Promise<ServiceRuntime> => loadServiceRuntime(service, signal)),
    ),
  ]);
  return { states, runtime };
}

async function loadSyncStates(signal: AbortSignal) {
  const page = await listDataSources(1, WORKBENCH_LIMIT, undefined, signal);
  return Promise.all(
    page.data.map(async (datasource): Promise<SyncState> => {
      const logs = await listMetadataSyncLogs(datasource.id, 1, 1, signal);
      return { datasource, log: logs.data[0] ?? null };
    }),
  );
}

async function loadSubjectChecks(signal: AbortSignal) {
  const page = await listSubjects(1, WORKBENCH_LIMIT, undefined, signal);
  return Promise.all(
    page.data.map(async (subject): Promise<SubjectCheck> => ({
      subject,
      check: await getSubjectPublishCheck(subject.id, signal),
    })),
  );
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
      syncStates: syncStates.data.value ?? [],
      subjectChecks: subjectChecks.data.value ?? [],
      serviceStates: services.data.value?.states ?? [],
    }),
  );
  const attentionQueries = [overview, syncStates, subjectChecks, services];
  const attentionLoading = computed(() => attentionQueries.some((q) => q.isPending.value));
  const attentionFailed = computed(() => attentionQueries.some((q) => q.isError.value));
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

  const runtimeRows = computed(() =>
    [...(services.data.value?.runtime ?? [])]
      .sort((a, b) => b.todayCalls - a.todayCalls)
      .slice(0, 5),
  );

  const queries = [overview, publishedTotal, services, syncStates, subjectChecks];
  const updatedAt = computed(() => Math.max(0, ...queries.map((q) => q.dataUpdatedAt.value)));
  const refreshing = computed(() => queries.some((q) => q.isFetching.value));
  const failed = computed(() => queries.some((q) => q.isError.value));

  const refresh = () => queryClient.invalidateQueries({ queryKey: workbenchKeys.all });

  return {
    counts,
    publishedTotal: publishedTotal.data,
    attention,
    attentionLoading,
    attentionFailed,
    truncated,
    releases,
    runtimeRows,
    servicesLoading: services.isPending,
    servicesFailed: services.isError,
    updatedAt,
    refreshing,
    failed,
    refresh,
  };
}
