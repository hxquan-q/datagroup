import { post } from "./http";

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

export interface PreviewResponse {
  items: AssistantDraftItem[];
  llm_configured: boolean;
}

export function previewAssistant(subjectId: string, dictionaryBase64: string | null, instructions: string) {
  return post<PreviewResponse>(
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
