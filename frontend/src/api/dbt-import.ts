import { post } from "./http";

export type DbtImportStatus = "BOUND" | "NEW" | "UPDATE" | "CONFLICT" | "UNBOUND" | "UNSUPPORTED";

export interface DbtImportItem {
  id: string;
  kind: "MODEL" | "METRIC" | "RELATION";
  name: string;
  status: DbtImportStatus;
  existing_id?: string;
  existing_revision?: number;
  bindings: { field: string; table_id: string; schema?: string; table: string; column?: string }[];
  issues: { code: string; reference: string; reason: string }[];
  /** Stored fields a metric update would overwrite; a missing value is empty. Empty for other items. */
  changes: { field: string; before?: string | null; after?: string | null }[];
}

export interface DbtImportPreview {
  /** Binds selected mappings to the current preview for draft-only apply. */
  token: string;
  /** Relation entries carry declared cardinality; preview does not check key uniqueness. */
  items: DbtImportItem[];
}

export interface DbtImportPayload {
  /** YAML containing dbt semantic_models and metrics definitions. */
  yaml: string;
}

function importPath(subjectId: string) {
  return `/v1/subjects/${encodeURIComponent(subjectId)}/metrics/dbt-import`;
}

export function previewDbtImport(subjectId: string, yaml: string) {
  return post<DbtImportPreview, DbtImportPayload>(`${importPath(subjectId)}/preview`, { yaml });
}

export function applyDbtImport(
  subjectId: string,
  yaml: string,
  token: string,
  selectedIds: string[],
) {
  return post<{ items: string[] }>(`${importPath(subjectId)}/apply`, {
    yaml,
    token,
    selected_ids: selectedIds,
  });
}
