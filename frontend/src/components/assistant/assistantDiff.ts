import type { AssistantProposal } from "~/api/assistantChat";
import type { AssistantDraftItem } from "~/api/assistant";

export type ReviewProposal = Omit<
  AssistantProposal,
  "result_id" | "secret" | "last_error" | "change"
> &
  Partial<Pick<AssistantProposal, "result_id" | "secret" | "last_error">> & {
    change: Omit<AssistantProposal["change"], "kind"> & { kind: string };
  };

export type ProposalDiffField = {
  field: string;
  /** i18n key for the field name; absent when the field has no label. */
  label?: string;
  before?: string;
  after: string;
};

export type ProposalCascade = { field: string; label?: string; count: number };

export type ProposalDiff = {
  kind: string;
  target: string;
  reason: string;
  action: string;
  remove: boolean;
  fields: ProposalDiffField[];
  /** Objects removed along with the target, as counted by the drafted change. */
  cascade: ProposalCascade[];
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
  type: "datasource.databaseType",
  jdbc_url: "datasource.jdbcUrl",
  username: "common.username",
  schema: "common.schema",
  sync: "assistantChat.fields.dataSource",
  tables: "subjectWorkspace.assets.tables",
  metrics: "subjectWorkspace.assets.metrics",
  terms: "subjectWorkspace.assets.terms",
  term_relations: "assistantChat.fields.termRelations",
  table_relations: "assistantChat.fields.tableRelations",
  validation_cases: "assistantChat.fields.validationCases",
  concepts: "subjectWorkspace.assets.concepts",
  concept_relations: "assistantChat.fields.conceptRelations",
  concept: "ontology.concept",
  fact_schema: "metric.factSchema",
  fact_table_name: "metric.factTable",
  fact_column: "relation.factColumn",
  dimension_column: "relation.dimensionColumn",
  measure_expression: "metric.measureExpression",
  dimension_mappings: "assistantChat.fields.dimensionMappings",
  permission_dimension: "metric.permissionDimension",
  sql_template: "metric.sqlTemplate",
  parameters: "metric.parameters",
  timeout: "metric.timeout",
  max_rows: "metric.maxRows",
};

/** Actions that drop the target itself rather than editing its fields. */
const deleteActions = new Set(["delete"]);

/** Actions whose current_value counts the objects that go with the target. */
const cascadeActions = new Set(["delete", "remove_tables"]);

/** Machine references carry an id suffix (single or plural) and are never shown on a card. */
export function isVisibleField(field: string) {
  return !field.endsWith("_id") && !field.endsWith("_ids");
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

function displayDimension(value: unknown) {
  if (!value || typeof value !== "object") return displayValue(value);
  const { name, schema, table_name: table, column } = value as Record<string, unknown>;
  const qualified = [schema, table, column].filter((part) => typeof part === "string").join(".");
  return qualified ? `${displayValue(name)}（${qualified}）` : displayValue(name);
}

function displayField(field: string, value: unknown) {
  if (field !== "dimension_mappings" || !Array.isArray(value)) return displayValue(value);
  return value.map(displayDimension).join("\n");
}

/** An empty list carries nothing to show, so its row is dropped. */
function isEmptyList(value: unknown) {
  return Array.isArray(value) && value.length === 0;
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
  const remove = deleteActions.has(change.field);
  const after = parseObject(change.proposed_value);
  const before = parseObject(change.current_value);
  const cascade = cascadeActions.has(change.field) && before ? countCascade(before) : [];
  const fields: ProposalDiffField[] = [];
  if (after) {
    for (const [field, value] of Object.entries(after)) {
      if (!isVisibleField(field) || isEmptyList(value)) continue;
      const next = displayField(field, value);
      const previous =
        before && Object.hasOwn(before, field) ? displayValue(before[field]) : undefined;
      fields.push({
        field,
        label: fieldLabel(field),
        before: previous !== undefined && previous !== next ? previous : undefined,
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
    remove: change.field === "delete",
    fields,
    cascade,
  };
}

function countCascade(counts: Record<string, unknown>): ProposalCascade[] {
  return Object.keys(counts)
    .filter((field) => {
      const value = counts[field];
      return isVisibleField(field) && typeof value === "number" && value > 0;
    })
    .sort((a, b) => cascadeOrder(a) - cascadeOrder(b))
    .map((field) => ({ field, label: cascadeLabel(field), count: counts[field] as number }));
}

/** A subject keeps its tables; a delete only drops the association with them. */
const cascadeLabelOverrides: Record<string, string> = {
  tables: "assistantChat.fields.relatedTables",
};

function cascadeLabel(field: string) {
  return cascadeLabelOverrides[field] ?? fieldLabel(field);
}

/** Shared order of the objects a delete takes with it, so cards read the same way. */
const cascadeOrderKeys = [
  "tables",
  "terms",
  "term_relations",
  "metrics",
  "validation_cases",
  "table_relations",
  "concepts",
  "concept_relations",
];

function cascadeOrder(field: string) {
  const index = cascadeOrderKeys.indexOf(field);
  return index < 0 ? cascadeOrderKeys.length : index;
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

/** Whether the latest failed apply was a stale-target conflict, which the card shows as the conflict notice. */
export function lastErrorIsConflict(raw?: string | null) {
  return Boolean(raw?.startsWith("SM_ASSISTANT_CONFLICT:"));
}

/** Message of a failed apply, without its error code; null when there is nothing to show. */
export function lastErrorText(raw?: string | null) {
  if (!raw) return null;
  const separator = raw.indexOf(":");
  const code = separator < 0 ? "" : raw.slice(0, separator).trim();
  if (code === "SM_ASSISTANT_CONFLICT") return null;
  const message = separator < 0 ? raw : raw.slice(separator + 1);
  const trimmed = message.trim();
  return trimmed || null;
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
