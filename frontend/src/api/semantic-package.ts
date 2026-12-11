import { normalizeError } from "./error";
import { http, post } from "./http";

/** Exports and imports read whole data sources and connect to the target, so they get a long timeout. */
const TRANSFER_TIMEOUT = 300_000;

export const SEMANTIC_PACKAGE_FORMAT = "xiaoai.semantic-package";
export const SEMANTIC_PACKAGE_VERSION = 1;

/** Connection facts of the exported data source; the package never contains a password. */
export interface SemanticPackageDataSource {
  name: string;
  description?: string | null;
  type: string;
  jdbc_url: string;
  username: string;
}

export interface SemanticPackageColumn {
  name: string;
  values?: unknown[];
  [field: string]: unknown;
}

export interface SemanticPackageTable {
  schema?: string | null;
  name: string;
  columns?: SemanticPackageColumn[];
  [field: string]: unknown;
}

export interface SemanticPackageSubject {
  name: string;
  tables?: unknown[];
  terms?: unknown[];
  relations?: unknown[];
  concepts?: unknown[];
  concept_relations?: unknown[];
  metrics?: unknown[];
  validation_cases?: unknown[];
  [field: string]: unknown;
}

export interface SemanticPackageMcpService {
  code: string;
  name: string;
  [field: string]: unknown;
}

/** The exported file. The client only reads it for the summary and sends it back unchanged. */
export interface SemanticPackage {
  format: typeof SEMANTIC_PACKAGE_FORMAT;
  version: number;
  exported_at?: string;
  platform_version?: string;
  data_source: SemanticPackageDataSource;
  tables?: SemanticPackageTable[];
  subjects?: SemanticPackageSubject[];
  mcp_services?: SemanticPackageMcpService[];
  [field: string]: unknown;
}

export type SemanticPackageParseError =
  "INVALID_JSON" | "NOT_A_PACKAGE" | "UNSUPPORTED_VERSION" | "INVALID_CONTENT";

export type SemanticPackageParseResult =
  { ok: true; value: SemanticPackage } | { ok: false; error: SemanticPackageParseError };

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function isOptionalList(value: unknown) {
  return value === undefined || value === null || Array.isArray(value);
}

/** Parses a package file; anything that is not a version 1 semantic package is rejected. */
export function parseSemanticPackage(text: string): SemanticPackageParseResult {
  let value: unknown;
  try {
    value = JSON.parse(text);
  } catch {
    return { ok: false, error: "INVALID_JSON" };
  }
  if (!isRecord(value) || value.format !== SEMANTIC_PACKAGE_FORMAT) {
    return { ok: false, error: "NOT_A_PACKAGE" };
  }
  if (value.version !== SEMANTIC_PACKAGE_VERSION) {
    return { ok: false, error: "UNSUPPORTED_VERSION" };
  }
  const source = value.data_source;
  const valid =
    isRecord(source) &&
    typeof source.name === "string" &&
    typeof source.type === "string" &&
    typeof source.jdbc_url === "string" &&
    isOptionalList(value.tables) &&
    isOptionalList(value.subjects) &&
    isOptionalList(value.mcp_services) &&
    ((value.tables as unknown[] | null | undefined) ?? []).every(
      (table) => isRecord(table) && isOptionalList(table.columns),
    ) &&
    ((value.subjects as unknown[] | null | undefined) ?? []).every(isRecord);
  if (!valid) return { ok: false, error: "INVALID_CONTENT" };
  return { ok: true, value: value as SemanticPackage };
}

export interface SemanticPackageCounts {
  tables: number;
  columns: number;
  subjects: number;
  metrics: number;
  terms: number;
  relations: number;
  validation_cases: number;
  concepts: number;
  concept_relations: number;
  mcp_services: number;
}

export function countSemanticPackage(pkg: SemanticPackage): SemanticPackageCounts {
  const tables = pkg.tables ?? [];
  const subjects = pkg.subjects ?? [];
  const sum = (pick: (subject: SemanticPackageSubject) => unknown[] | undefined) =>
    subjects.reduce((total, subject) => total + (pick(subject)?.length ?? 0), 0);
  return {
    tables: tables.length,
    columns: tables.reduce((total, table) => total + (table.columns?.length ?? 0), 0),
    subjects: subjects.length,
    metrics: sum((subject) => subject.metrics),
    terms: sum((subject) => subject.terms),
    relations: sum((subject) => subject.relations),
    validation_cases: sum((subject) => subject.validation_cases),
    concepts: sum((subject) => subject.concepts),
    concept_relations: sum((subject) => subject.concept_relations),
    mcp_services: (pkg.mcp_services ?? []).length,
  };
}

export interface SemanticPackageConnection {
  name: string;
  description: string;
  jdbc_url: string;
  username: string;
  password: string;
}

export type SemanticPackageTarget =
  | { mode: "NEW"; connection: SemanticPackageConnection }
  | { mode: "EXISTING"; data_source_id: string };

/** Both target forms of the wizard; only the chosen mode reaches the request. */
export interface SemanticPackageTargetForm {
  mode: "NEW" | "EXISTING";
  connection: SemanticPackageConnection;
  dataSourceId: string;
}

export function toSemanticPackageTarget(form: SemanticPackageTargetForm): SemanticPackageTarget {
  if (form.mode === "EXISTING") return { mode: "EXISTING", data_source_id: form.dataSourceId };
  const { name, description, jdbc_url, username, password } = form.connection;
  return {
    mode: "NEW",
    connection: {
      name: name.trim(),
      description: description.trim(),
      jdbc_url: jdbc_url.trim(),
      username: username.trim(),
      password,
    },
  };
}

export const SEMANTIC_PACKAGE_CATEGORIES = [
  "tables",
  "columns",
  "column_values",
  "subjects",
  "terms",
  "relations",
  "concepts",
  "concept_relations",
  "metrics",
  "validation_cases",
  "mcp_services",
] as const;

export const SEMANTIC_PACKAGE_REASON_CODES = [
  "TABLE_MISSING_IN_TARGET",
  "COLUMN_MISSING_IN_TARGET",
  "DEPENDS_ON_SKIPPED",
  "AMBIGUOUS_MATCH",
  "MCP_CODE_TAKEN",
  "NOT_PERMITTED",
] as const;

export interface SemanticPackageCategory {
  key: string;
  created: number;
  updated: number;
  unchanged: number;
  skipped: number;
}

export interface SemanticPackageSkippedItem {
  category: string;
  key: string;
  reason_code: string;
  reason?: string | null;
}

export interface SemanticPackageWarning {
  code: string;
  message: string;
}

export interface SemanticPackagePreview {
  /** Binds the apply request to this preview; a changed target makes it stale. */
  token: string;
  target: { mode: "NEW" | "EXISTING"; data_source_id: string | null; name: string };
  categories: SemanticPackageCategory[];
  skipped: SemanticPackageSkippedItem[];
  warnings: SemanticPackageWarning[];
}

export interface SemanticPackageImportedService {
  id: string;
  code: string;
  name: string;
  status: string;
}

export interface SemanticPackageApplyResult {
  data_source_id: string;
  categories: SemanticPackageCategory[];
  skipped: SemanticPackageSkippedItem[];
  mcp_services: SemanticPackageImportedService[];
}

export interface SemanticPackagePreviewRequest {
  package: SemanticPackage;
  target: SemanticPackageTarget;
}

export interface SemanticPackageApplyRequest extends SemanticPackagePreviewRequest {
  token: string;
}

/** Categories in the package order; categories the client does not know keep their place at the end. */
export function orderCategories(categories: SemanticPackageCategory[]) {
  const rank = (key: string) => {
    const index = (SEMANTIC_PACKAGE_CATEGORIES as readonly string[]).indexOf(key);
    return index === -1 ? SEMANTIC_PACKAGE_CATEGORIES.length : index;
  };
  return [...categories].sort((a, b) => rank(a.key) - rank(b.key));
}

type Translate = (key: string) => string;

export function categoryLabel(key: string, t: Translate) {
  return (SEMANTIC_PACKAGE_CATEGORIES as readonly string[]).includes(key)
    ? t(`semanticPackage.categories.${key}`)
    : key;
}

/** The backend's reason text wins; the localized code label covers an empty reason. */
export function skippedReason(item: SemanticPackageSkippedItem, t: Translate) {
  if (item.reason?.trim()) return item.reason.trim();
  return (SEMANTIC_PACKAGE_REASON_CODES as readonly string[]).includes(item.reason_code)
    ? t(`semanticPackage.reasons.${item.reason_code}`)
    : item.reason_code;
}

/** Business code of an apply whose preview no longer matches the target. */
export const STALE_PREVIEW_CODE = "SM042";

/** An apply whose preview no longer matches the target is rejected with 409 and `SM042`. */
export function isStalePreview(error: unknown) {
  const failure = normalizeError(error);
  return failure.status === 409 && failure.code === STALE_PREVIEW_CODE;
}

/** Reads the file name from `filename*` (RFC 5987) or `filename` of a Content-Disposition header. */
export function attachmentFilename(header: string | null | undefined) {
  if (!header) return undefined;
  const encoded = /filename\*\s*=\s*(?:UTF-8|utf-8)''([^;]+)/.exec(header)?.[1];
  if (encoded) {
    try {
      return decodeURIComponent(encoded.trim().replace(/^"|"$/g, ""));
    } catch {
      // A malformed encoded name falls back to the plain filename parameter.
    }
  }
  const plain = /filename\s*=\s*("([^"]*)"|[^;]+)/.exec(header);
  return (plain?.[2] ?? plain?.[1])?.trim() || undefined;
}

export interface SemanticPackageFile {
  blob: Blob;
  filename?: string;
}

/** Downloads the package of a data source. Error bodies stay JSON so the backend message survives. */
export function exportSemanticPackage(
  dataSourceId: string,
  signal?: AbortSignal,
): Promise<SemanticPackageFile> {
  return http.get<unknown, SemanticPackageFile>(
    `/v1/data-sources/${encodeURIComponent(dataSourceId)}/semantic-package`,
    {
      signal,
      timeout: TRANSFER_TIMEOUT,
      responseType: "text",
      transformResponse: (body: string, headers, status) => {
        if (status !== undefined && (status < 200 || status >= 300)) {
          try {
            return JSON.parse(body);
          } catch {
            return body;
          }
        }
        return {
          blob: new Blob([body], { type: "application/json;charset=utf-8" }),
          filename: attachmentFilename(String(headers.get("content-disposition") ?? "")),
        };
      },
    },
  );
}

export function previewSemanticPackage(body: SemanticPackagePreviewRequest, signal?: AbortSignal) {
  return post<SemanticPackagePreview, SemanticPackagePreviewRequest>(
    "/v1/semantic-packages/preview",
    body,
    signal,
    TRANSFER_TIMEOUT,
  );
}

export function applySemanticPackage(body: SemanticPackageApplyRequest, signal?: AbortSignal) {
  return post<SemanticPackageApplyResult, SemanticPackageApplyRequest>(
    "/v1/semantic-packages/apply",
    body,
    signal,
    TRANSFER_TIMEOUT,
  );
}
