import {
  getDataScope,
  getMcpServicePublishCheck,
  type DataScopeItem,
  type McpChangeObjectType,
  type McpServiceDiffVO,
  type McpServicePublishCheckVO,
  type McpServicePublishIssue,
  type McpServiceReleaseSummary,
} from "~/api/mcp-service";
import { getSubjectPublishCheck, type PublishCheck } from "~/api/validation-case";

export type DraftChangeKind = "added" | "modified" | "deleted";

/** One row of the pending-changes table; `tab` is the config tab where the object is edited. */
export interface DraftChange {
  key: string;
  objectType: McpChangeObjectType;
  component: string;
  name?: string;
  kind: DraftChangeKind;
  actorName?: string | null;
  modifiedAt?: string | null;
  before?: Record<string, unknown> | null;
  after?: Record<string, unknown> | null;
  tab?: "basic" | "scope" | "tools" | "prompts";
}

const COMPONENT_TABS: Partial<Record<string, DraftChange["tab"]>> = {
  BASIC_INFO: "basic",
  DATA_SCOPE: "scope",
  TOOLS: "tools",
  PROMPTS: "prompts",
};

const COMPONENT_BY_TYPE: Record<string, string> = {
  BASIC_INFO: "BASIC_INFO",
  DATA_SCOPE: "DATA_SCOPE",
  TOOL: "TOOLS",
  PROMPT: "PROMPTS",
  METRIC: "METRICS",
  TABLE_RELATION: "TABLE_RELATIONS",
  CONCEPT: "ONTOLOGY",
  CONCEPT_RELATION: "ONTOLOGY",
};

/** Lists the server's object-level changes, one row per change, in the order the server returns them. */
export function buildDraftChanges(diff: McpServiceDiffVO | null): DraftChange[] {
  if (!diff?.has_changes) return [];
  return (diff.changes ?? []).map((change, index) => {
    const component = COMPONENT_BY_TYPE[change.object_type] ?? change.object_type;
    const kind = change.action.toLowerCase() as DraftChangeKind;
    const name = change.object_name ?? undefined;
    return {
      key: `${component}-${kind}-${name ?? index}-${index}`,
      objectType: change.object_type,
      component,
      name,
      kind,
      actorName: change.modified_by_name || change.modified_by || null,
      modifiedAt: change.modified_at ?? null,
      before: change.before ?? null,
      after: change.after ?? null,
      tab: COMPONENT_TABS[component],
    };
  });
}

export type ReleaseCheckKey = "scope" | "metrics" | "ontology" | "validation" | "tools" | "other";

export interface ReleaseIssueLine {
  code: string;
  count: number;
  blocking: boolean;
  /** Server text, kept for issues listed per object and for codes the console has no label for. */
  message?: string;
  /** First subject reporting this issue, for the fix link. */
  subjectId?: string;
  resourceId?: string;
}

export interface ReleaseCheckRow {
  key: ReleaseCheckKey;
  blockers: number;
  warnings: number;
  lines: ReleaseIssueLine[];
}

export interface SubjectReleaseCheck {
  subjectId: string;
  check: PublishCheck;
}

/** The subject tab and query key that open one object of each non-metric kind. */
const OBJECT_LINKS = {
  concept: { tab: "concepts", key: "concept" },
  concept_relation: { tab: "concepts", key: "concept_relation" },
  table_relation: { tab: "relations", key: "table_relation" },
  validation_case: { tab: "validation", key: "case_selected" },
} as const;

/**
 * Gate issues that name one object in a localized message, by the kind of object their
 * resource_id refers to; each is listed per object and links to it.
 */
const REFERENCE_BY_CODE: Record<string, "metric" | keyof typeof OBJECT_LINKS> = {
  METRIC_TABLE_OUT_OF_SCOPE: "metric",
  METRIC_TABLE_AMBIGUOUS: "metric",
  METRIC_COLUMN_MISSING: "metric",
  FIRST_PASS_DEFINITION_INVALID: "metric",
  METRIC_PERMISSION_BINDING_INVALID: "metric",
  ONTOLOGY_METRIC_FACT_MISMATCH: "metric",
  ONTOLOGY_DIMENSION_UNMAPPED: "metric",
  ONTOLOGY_MAPPING_INVALID: "concept",
  ONTOLOGY_RELATION_INVALID: "concept_relation",
  ONTOLOGY_CARDINALITY_UNKNOWN: "concept_relation",
  ONTOLOGY_CARDINALITY_CONFLICT: "concept_relation",
  DANGLING_RELATION: "table_relation",
  VALIDATION_FAILED: "validation_case",
  VALIDATION_NOT_RUN: "validation_case",
  VALIDATION_STALE: "validation_case",
};
const METRIC_REFERENCE_CODES = Object.keys(REFERENCE_BY_CODE).filter(
  (code) => REFERENCE_BY_CODE[code] === "metric",
);

/** Issue codes of SubjectPublishGate plus the two service-level checks, by check row. */
const ROW_BY_CODE: Record<string, ReleaseCheckKey> = {
  SCOPE_EMPTY: "scope",
  MISSING_TABLE: "scope",
  DANGLING_RELATION: "scope",
  ...Object.fromEntries(METRIC_REFERENCE_CODES.map((code) => [code, "metrics"] as const)),
  INVALID_METRIC_SQL: "metrics",
  FIRST_PASS_DIALECT_UNSUPPORTED: "metrics",
  METRIC_DESCRIPTION_MISSING: "metrics",
  TIME_WINDOW_MISSING: "metrics",
  ONTOLOGY_MAPPING_INVALID: "ontology",
  ONTOLOGY_RELATION_INVALID: "ontology",
  ONTOLOGY_CARDINALITY_UNKNOWN: "ontology",
  ONTOLOGY_CARDINALITY_CONFLICT: "ontology",
  ONTOLOGY_METRIC_FACT_MISMATCH: "ontology",
  ONTOLOGY_DIMENSION_UNMAPPED: "ontology",
  VALIDATION_FAILED: "validation",
  VALIDATION_NOT_RUN: "validation",
  VALIDATION_STALE: "validation",
  VALIDATION_ACCESS_REQUIRED: "validation",
  WRITE_TOOLS_ENABLED: "tools",
  PERMISSION_DIMENSION_SQL_BYPASS: "tools",
};

const rowOf = (code: string): ReleaseCheckKey =>
  ROW_BY_CODE[code] ?? (code.startsWith("ONTOLOGY_") ? "ontology" : "other");

const SUBJECT_TAB_BY_CODE: Record<string, string> = {
  MISSING_TABLE: "tables",
  TIME_WINDOW_MISSING: "tables",
  DANGLING_RELATION: "relations",
  ...Object.fromEntries(METRIC_REFERENCE_CODES.map((code) => [code, "metrics"] as const)),
  INVALID_METRIC_SQL: "metrics",
  FIRST_PASS_DIALECT_UNSUPPORTED: "metrics",
  METRIC_DESCRIPTION_MISSING: "metrics",
  ONTOLOGY_METRIC_FACT_MISMATCH: "concepts",
  ONTOLOGY_DIMENSION_UNMAPPED: "concepts",
  VALIDATION_FAILED: "validation",
  VALIDATION_NOT_RUN: "validation",
  VALIDATION_STALE: "validation",
  VALIDATION_ACCESS_REQUIRED: "validation",
};

export interface SubjectIssueLink {
  path: string;
  /** Names exactly one object; the other object keys are undefined so a merged query drops them. */
  query?: Record<string, string | undefined>;
}

/**
 * Where a publish gate issue is fixed: the named object when the issue carries its id, else the
 * subject tab for the code; unknown codes open the subject's full check.
 */
export function subjectIssueLink(
  subjectId: string,
  code: string,
  resourceId?: string,
): SubjectIssueLink {
  const subject = `/subjects/${encodeURIComponent(subjectId)}`;
  const reference = resourceId ? REFERENCE_BY_CODE[code] : undefined;
  if (reference === "metric")
    return { path: `${subject}/metrics/${encodeURIComponent(resourceId!)}` };
  if (reference) {
    const { tab, key } = OBJECT_LINKS[reference];
    const cleared = Object.values(OBJECT_LINKS).map((link) => [link.key, undefined] as const);
    return {
      path: `${subject}/${tab}`,
      query: { ...Object.fromEntries(cleared), [key]: resourceId },
    };
  }
  const tab = SUBJECT_TAB_BY_CODE[code] ?? (code.startsWith("ONTOLOGY_") ? "concepts" : "impact");
  return { path: `${subject}/${tab}` };
}

export interface ServiceReleaseIssue {
  code: string;
  count: number;
  blocking: boolean;
  message?: string;
}

const SERVICE_ISSUE_CODES = new Set([
  "SCOPE_EMPTY",
  "WRITE_TOOLS_ENABLED",
  "PERMISSION_DIMENSION_SQL_BYPASS",
]);

/**
 * Groups the server publish gate of every subject in scope and the service-level check into the
 * rows of the release check. Blockers are exactly what POST /publish rejects; warnings never block.
 */
export function buildReleaseChecks(input: {
  subjects: SubjectReleaseCheck[];
  serviceIssues?: ServiceReleaseIssue[];
}): ReleaseCheckRow[] {
  const order: ReleaseCheckKey[] = ["scope", "metrics", "ontology", "validation", "tools", "other"];
  const rows = new Map(
    order.map((key) => [key, { key, blockers: 0, warnings: 0, lines: [] } as ReleaseCheckRow]),
  );
  const add = (line: ReleaseIssueLine) => {
    if (line.count <= 0) return;
    const row = rows.get(rowOf(line.code))!;
    if (line.blocking) row.blockers += line.count;
    else row.warnings += line.count;
    const same = row.lines.find(
      (item) =>
        item.code === line.code &&
        item.blocking === line.blocking &&
        item.message === line.message &&
        item.resourceId === line.resourceId,
    );
    if (same) same.count += line.count;
    else row.lines.push({ ...line });
  };

  for (const line of input.serviceIssues ?? []) add(line);

  for (const { subjectId, check } of input.subjects) {
    for (const [issues, blocking] of [
      [check.blockers, true],
      [check.warnings, false],
    ] as const) {
      for (const issue of issues) {
        const reference = issue.code in REFERENCE_BY_CODE;
        add({
          code: issue.code,
          count: 1,
          blocking,
          message: !reference && issue.code in ROW_BY_CODE ? undefined : issue.message,
          ...(reference && issue.resource_id ? { resourceId: issue.resource_id } : {}),
          subjectId,
        });
      }
    }
  }
  return order
    .map((key) => rows.get(key)!)
    .filter((row) => row.key !== "other" || row.lines.length);
}

const isServiceIssue = (issue: McpServicePublishIssue, serviceId: string) =>
  SERVICE_ISSUE_CODES.has(issue.code) || issue.resource_id === serviceId;

/** Service-level rows come from GET /v1/mcp-services/{id}/publish-check; subject issues stay per subject. */
export function buildServiceReleaseRows(
  serviceId: string,
  check: McpServicePublishCheckVO,
): ReleaseCheckRow[] {
  if (!Array.isArray(check.blockers) || !Array.isArray(check.warnings)) {
    throw new Error("Invalid service publish check response");
  }
  const toLine = (issue: McpServicePublishIssue, blocking: boolean): ServiceReleaseIssue => ({
    code: issue.code,
    count: 1,
    blocking,
    message: issue.code in ROW_BY_CODE ? undefined : issue.message,
  });
  const serviceIssues = [
    ...check.blockers
      .filter((issue) => isServiceIssue(issue, serviceId))
      .map((i) => toLine(i, true)),
    ...check.warnings
      .filter((issue) => isServiceIssue(issue, serviceId))
      .map((i) => toLine(i, false)),
  ];
  return buildReleaseChecks({ subjects: [], serviceIssues }).filter((row) => row.lines.length);
}

export interface ScopedReleaseSubject {
  id: string;
  name: string;
  check: PublishCheck | null;
  rows: ReleaseCheckRow[];
}

export interface ServiceReleaseCheck {
  /** Tenant scope metadata comes only from the selected service response. */
  subjects: ScopedReleaseSubject[];
  sources: { id: string; name: string }[];
  serviceRows: ReleaseCheckRow[];
  blockers: number;
  warnings: number;
  complete: boolean;
}

export function uniqueServiceScope(
  items: readonly DataScopeItem[],
  type: DataScopeItem["scope_type"],
) {
  return [
    ...new Map(
      items
        .filter((item) => item.scope_type === type && item.reference_id)
        .map((item) => [
          item.reference_id,
          { id: item.reference_id, name: item.reference_name || item.reference_id },
        ]),
    ).values(),
  ];
}

async function readScopedReleaseSubject(
  subject: Pick<ScopedReleaseSubject, "id" | "name">,
  signal?: AbortSignal,
): Promise<ScopedReleaseSubject> {
  signal?.throwIfAborted();
  try {
    const check = await getSubjectPublishCheck(subject.id, signal);
    if (!Array.isArray(check.blockers) || !Array.isArray(check.warnings)) {
      return { id: subject.id, name: subject.name, check: null, rows: [] };
    }
    return {
      id: subject.id,
      name: subject.name,
      check,
      rows: buildReleaseChecks({
        subjects: [{ subjectId: subject.id, check }],
      }).filter((row) => row.lines.length),
    };
  } catch (error) {
    if (signal?.aborted) throw error;
    // The service reader may not be allowed to see every subject. Keep independent reports.
    return { id: subject.id, name: subject.name, check: null, rows: [] };
  }
}

export interface ServiceReleaseProgress {
  completed: number;
  total: number;
}

// This queue is per service check, not a claim about production rate limits.
const SUBJECT_PREFLIGHT_CONCURRENCY = 4;

async function readScopedReleaseQueue(
  subjects: readonly Pick<ScopedReleaseSubject, "id" | "name">[],
  signal?: AbortSignal,
  onProgress?: (progress: ServiceReleaseProgress) => void,
) {
  signal?.throwIfAborted();
  const results = new Array<ScopedReleaseSubject>(subjects.length);
  let next = 0;
  let completed = 0;
  onProgress?.({ completed, total: subjects.length });
  await Promise.all(
    Array.from({ length: Math.min(subjects.length, SUBJECT_PREFLIGHT_CONCURRENCY) }, async () => {
      while (next < subjects.length) {
        signal?.throwIfAborted();
        const index = next++;
        results[index] = await readScopedReleaseSubject(subjects[index]!, signal);
        signal?.throwIfAborted();
        onProgress?.({ completed: ++completed, total: subjects.length });
      }
    }),
  );
  return results;
}

function summarizeServiceReleaseCheck(
  data: Pick<ServiceReleaseCheck, "serviceRows" | "subjects" | "sources">,
): ServiceReleaseCheck {
  const { serviceRows, subjects } = data;
  return {
    ...data,
    blockers:
      serviceRows.reduce((sum, row) => sum + row.blockers, 0) +
      subjects.reduce((sum, subject) => sum + (subject.check?.blockers.length ?? 0), 0),
    warnings:
      serviceRows.reduce((sum, row) => sum + row.warnings, 0) +
      subjects.reduce((sum, subject) => sum + (subject.check?.warnings.length ?? 0), 0),
    complete: subjects.every((subject) => subject.check !== null),
  };
}

/** Only failed recorded topic reads are retried; successful report records are kept by identity. */
export async function retryMissingServiceReleaseSubjects(
  baseline: ServiceReleaseCheck,
  signal?: AbortSignal,
  onProgress?: (progress: ServiceReleaseProgress) => void,
): Promise<ServiceReleaseCheck> {
  const retried = new Map(
    (
      await readScopedReleaseQueue(
        baseline.subjects.filter((subject) => !subject.check),
        signal,
        onProgress,
      )
    ).map((subject) => [subject.id, subject]),
  );
  return summarizeServiceReleaseCheck({
    subjects: baseline.subjects.map((subject) => retried.get(subject.id) ?? subject),
    sources: baseline.sources,
    serviceRows: baseline.serviceRows,
  });
}

export async function loadServiceReleaseCheck(
  serviceId: string,
  signal?: AbortSignal,
  onProgress?: (progress: ServiceReleaseProgress) => void,
): Promise<ServiceReleaseCheck> {
  const [scope, serviceCheck] = await Promise.all([
    getDataScope(serviceId, signal),
    getMcpServicePublishCheck(serviceId, signal),
  ]);
  const items = scope.items ?? [];
  const subjects = await readScopedReleaseQueue(
    uniqueServiceScope(items, "SUBJECT"),
    signal,
    onProgress,
  );
  return summarizeServiceReleaseCheck({
    subjects,
    sources: uniqueServiceScope(items, "DATA_SOURCE"),
    serviceRows: buildServiceReleaseRows(serviceId, serviceCheck),
  });
}

const SUMMARY_ACTION_KEYS: Record<string, string> = {
  added: "added",
  modified: "modified",
  deleted: "deleted",
};

/** One localized line naming each object type and action a release changed; empty for old snapshots. */
export function releaseSummaryText(
  summary: McpServiceReleaseSummary | null | undefined,
  t: (key: string, named?: Record<string, unknown>) => string,
): string {
  if (!summary) return "";
  if (summary.first_release) return t("mcpService.release.historyFirstRelease");
  const items = summary.items ?? [];
  if (!items.length) return t("mcpService.release.historyNoObjectChanges");
  return items
    .map((item) => {
      const action = SUMMARY_ACTION_KEYS[item.action.toLowerCase()] ?? item.action.toLowerCase();
      const typeKey =
        item.count === 1
          ? `mcpService.release.summaryTypeOne.${item.object_type}`
          : `mcpService.release.summaryTypes.${item.object_type}`;
      return t("mcpService.release.summaryItem", {
        action: t(`mcpService.release.summaryActions.${action}`),
        count: item.count,
        type: t(typeKey),
      });
    })
    .join(t("mcpService.release.summarySeparator"));
}
