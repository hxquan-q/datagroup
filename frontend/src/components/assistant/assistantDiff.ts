import type { AssistantProposal } from "~/api/assistantChat";
import type { AssistantDraftItem } from "~/api/assistant";

export type ReviewProposal = Omit<AssistantProposal, "result_id" | "secret" | "change"> &
  Partial<Pick<AssistantProposal, "result_id" | "secret">> & {
    change: Omit<AssistantProposal["change"], "kind"> & { kind: string };
  };

export type ProposalDiffField = {
  field: string;
  /** i18n key for the field name; absent when the field has no label. */
  label?: string;
  before?: string;
  after: string;
};

export type ProposalDiff = {
  kind: string;
  target: string;
  reason: string;
  action: string;
  remove: boolean;
  fields: ProposalDiffField[];
};

const fieldLabels: Record<string, string> = {
  aliases: "common.aliases",
  description: "common.description",
  grain: "metric.grain",
  time_field: "metric.timeField",
  numerator_expression: "metric.numeratorExpression",
  denominator_expression: "metric.denominatorExpression",
  first_pass_dedup: "metric.firstPassDedup",
  code: "ontology.code",
  name: "common.name",
  definition: "ontology.definition",
  synonyms: "ontology.synonyms",
  primary_key_column: "ontology.primaryKey",
  display_column: "ontology.displayColumn",
  cardinality: "ontology.cardinality",
  model_name: "assistantSettings.modelName",
  base_url: "assistantChat.fields.baseUrl",
};

/** Machine references carry an id suffix and are never shown on a card. */
export function isVisibleField(field: string) {
  return !field.endsWith("_id");
}

export function fieldLabel(field: string) {
  return fieldLabels[field];
}

export function displayValue(value: unknown): string {
  if (value == null) return "";
  if (Array.isArray(value)) return value.map(displayValue).join(", ");
  if (typeof value === "object") return JSON.stringify(value);
  return String(value);
}

function parseObject(raw?: string | null): Record<string, unknown> | undefined {
  if (!raw || raw === "DELETE") return undefined;
  try {
    const value: unknown = JSON.parse(raw);
    return value && typeof value === "object" && !Array.isArray(value)
      ? (value as Record<string, unknown>)
      : undefined;
  } catch {
    return undefined;
  }
}

export function mapAssistantDiff(change: ReviewProposal["change"], current?: string): ProposalDiff {
  const remove = change.field === "delete";
  const after = parseObject(change.proposed_value);
  const before = parseObject(change.current_value);
  const fields: ProposalDiffField[] = [];
  if (after) {
    for (const [field, value] of Object.entries(after)) {
      if (!isVisibleField(field)) continue;
      const next = displayValue(value);
      const previous = before ? displayValue(before[field]) : undefined;
      fields.push({
        field,
        label: fieldLabel(field),
        before: before && previous !== next ? previous : undefined,
        after: next,
      });
    }
  } else if (!remove) {
    fields.push({
      field: change.field,
      label: fieldLabel(change.field),
      before: change.current_value ?? current,
      after: change.proposed_value,
    });
  }
  return {
    kind: change.kind,
    target: change.target_name,
    reason: change.reason,
    action: change.field,
    remove,
    fields,
  };
}

export function readCurrentDiffField(entity: object | undefined, field: string) {
  if (!entity || !Object.hasOwn(fieldLabels, field) || !Object.hasOwn(entity, field))
    return undefined;
  const value = (entity as Record<string, unknown>)[field];
  if (value == null) return "";
  if (typeof value === "string") return value;
  if (Array.isArray(value) && value.every((item) => typeof item === "string"))
    return value.join(", ");
  return undefined;
}

export function dictionaryAfter(
  item: Pick<AssistantDraftItem, "field" | "current_value" | "suggested_value">,
) {
  if (item.field !== "aliases") return item.suggested_value;
  return [
    ...new Set(
      `${item.current_value},${item.suggested_value}`
        .split(",")
        .map((value) => value.trim())
        .filter(Boolean),
    ),
  ].join(", ");
}

/** i18n key of the secret a proposal asks for; null when it needs none. */
export function secretLabel(secret: ReviewProposal["secret"]) {
  return secret ? `assistantChat.secret.${secret}` : null;
}

/** Non-empty secrets keyed by proposal id, ready to send with a batch apply. */
export function collectSecrets(ids: string[], secrets: Record<string, string | undefined>) {
  const payload: Record<string, string> = {};
  for (const id of ids) {
    const secret = secrets[id];
    if (secret) payload[id] = secret;
  }
  return payload;
}
