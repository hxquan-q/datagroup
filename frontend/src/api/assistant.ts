import { getBlob, post } from "./http";

export interface AssistantDraftItem {
  type: string;
  target_key: string;
  target: Record<string, unknown>;
  field: string;
  current_value: string;
  suggested_value: string;
  evidence: string | null;
  question: string | null;
  status: string;
  issues: string[];
}

export type UnmatchedRowReason =
  "NAME_MISSING" | "TABLE_NOT_FOUND" | "COLUMN_NOT_FOUND" | "COLUMN_AMBIGUOUS";

/** A dictionary row that matches no column by name; `row_number` is the row shown in Excel. */
export interface UnmatchedDictionaryRow {
  sheet: string;
  row_number: number;
  table_name: string;
  column_name: string;
  reason: UnmatchedRowReason;
}

export interface PreviewResponse {
  items: AssistantDraftItem[];
  unmatched_rows: UnmatchedDictionaryRow[];
  llm_configured: boolean;
}

interface AssistantPreviewPayload {
  dictionary_base64: string | null;
  /** Optional business context for interpreting dictionary field names and values. */
  instructions: string;
}

/** Downloads the blank field dictionary as an xlsx blob. */
export function downloadDictionaryTemplate(subjectId: string) {
  return getBlob(
    `/v1/subjects/${encodeURIComponent(subjectId)}/semantic-assistant/dictionary-template`,
  );
}

export function previewAssistant(
  subjectId: string,
  dictionaryBase64: string | null,
  instructions: string,
) {
  return post<PreviewResponse, AssistantPreviewPayload>(
    `/v1/subjects/${subjectId}/semantic-assistant/preview`,
    {
      dictionary_base64: dictionaryBase64,
      instructions,
    },
    undefined,
    130000,
  );
}

export function applyAssistantItem(subjectId: string, item: AssistantDraftItem) {
  return post<{ result: string }>(`/v1/subjects/${subjectId}/semantic-assistant/apply-item`, {
    type: item.type,
    target: item.target,
    field: item.field,
    suggested_value: item.suggested_value,
  });
}
