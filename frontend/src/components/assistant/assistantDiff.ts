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
  /** Raw values, shown when the field has no enumeration label. */
  before?: string;
  after: string;
  /** i18n keys for enumerated values, preferred over the raw values when present. */
  beforeKey?: string;
  afterKey?: string;
  /** List entries whose labels are translated per item, falling back to the raw value. */
  afterItems?: DiffItem[];
};

export type DiffItem = { text: string; key: string };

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
  /** Non-blocking notes the draft attaches to the change, shown one per line. */
  warnings: string[];
  /** Fixed consequences of the action, shown under the fields. */
  notices: string[];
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
  scopes: "mcpService.create.dataScopeSection",
  release_note: "mcpService.releaseNote",
  changes: "mcpService.release.changesTitle",
  warnings: "assistantChat.fields.warnings",
  tool_state: "assistantChat.fields.toolState",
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
  value: "assistantChat.fields.columnValue",
  status: "mcpService.status.label",
  target_status: "mcpService.qaLogs.triageStatus",
  reason: "mcpService.qaLogs.triageReason",
  check_entry: "assistantChat.fields.checkEntry",
};

/** Actions that drop the target itself rather than editing its fields. */
const deleteActions = new Set(["delete"]);

/** Actions whose current_value counts the objects that go with the target. */
const cascadeActions = new Set(["delete", "remove_tables"]);

/** Machine references carry an id-like suffix and are never shown on a card. */
export function isVisibleField(field: string) {
  return !field.endsWith("_id") && !field.endsWith("_ids") && !field.endsWith("_refs");
}

/** Labels that depend on the kind of object the field belongs to. */
const kindFieldLabels: Record<string, Record<string, string>> = {
  metric_create: { code: "metric.code" },
  mcp_service_create: { code: "mcpService.serviceCode" },
};

export function fieldLabel(field: string, kind?: string) {
  return (kind ? kindFieldLabels[kind]?.[field] : undefined) ?? fieldLabels[field];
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

/** Values the backend stores as codes but a reader should see as words. */
const valueLabels: Record<string, string> = {
  enabled: "assistantChat.values.enabled",
  disabled: "assistantChat.values.disabled",
  PUBLISHED: "mcpService.status.published",
  DISABLED: "mcpService.status.disabled",
  OPEN: "mcpService.qaLogs.triageStatuses.OPEN",
  RESOLVED: "mcpService.qaLogs.triageStatuses.RESOLVED",
  IGNORED: "mcpService.qaLogs.triageStatuses.IGNORED",
  WITHDRAWN: "mcpService.qaLogs.triageStatuses.WITHDRAWN",
  NONE: "mcpService.qaLogs.triageStatuses.NONE",
};

function valueLabel(value: unknown) {
  return typeof value === "string" ? valueLabels[value] : undefined;
}

/** Each MCP scope reads as a line of its own. */
function displayScopeList(field: string, value: unknown) {
  if (field !== "scopes" || !Array.isArray(value)) return undefined;
  return value.map(displayValue).join("\n");
}

/** Release changes name a service component, which the version page already translates. */
function changeItems(
  field: string,
  value: unknown,
  kind?: string,
  firstRelease = false,
): DiffItem[] | undefined {
  if (field !== "changes" || !Array.isArray(value) || kind === "qa_log_triage") return undefined;
  if (kind === "mcp_publish" && firstRelease) {
    return [{ text: "Initial release", key: "mcpService.release.firstReleaseChange" }];
  }
  return value.map((item) => ({
    text: displayValue(item),
    key: `mcpService.release.components.${displayValue(item)}`,
  }));
}

function displayQaChanges(field: string, value: unknown, kind?: string) {
  if (kind !== "qa_log_triage" || field !== "changes" || !Array.isArray(value)) return undefined;
  return value
    .map((entry) => {
      if (!entry || typeof entry !== "object") return displayValue(entry);
      const item = entry as Record<string, unknown>;
      const type = displayValue(item.object_type);
      const id = displayValue(item.object_id);
      const ref = item.after_ref ? ` (${displayValue(item.after_ref).slice(0, 12)})` : "";
      return `${type}:${id}${ref}`;
    })
    .join("\n");
}

export function mapAssistantDiff(change: ReviewProposal["change"], current?: string): ProposalDiff {
  const remove = deleteActions.has(change.field);
  const after = parseObject(change.proposed_value);
  const before = parseObject(change.current_value);
  const firstRelease =
    change.kind === "mcp_publish" &&
    before !== undefined &&
    Object.hasOwn(before, "active_version") &&
    before.active_version == null;
  const cascade = cascadeActions.has(change.field) && before ? countCascade(before) : [];
  const warnings =
    after?.warnings && Array.isArray(after.warnings) ? after.warnings.map(displayValue) : [];
  const fields: ProposalDiffField[] = [];
  if (after) {
    for (const [field, value] of Object.entries(after)) {
      if (
        !isVisibleField(field) ||
        isEmptyList(value) ||
        field === "warnings" ||
        field === "expected_status" ||
        field === "expected_updated_at"
      )
        continue;
      const show = (shown: unknown) =>
        displayQaChanges(field, shown, change.kind) ??
        displayScopeList(field, shown) ??
        displayField(field, shown);
      const next = show(value);
      const previous = before && Object.hasOwn(before, field) ? show(before[field]) : undefined;
      fields.push({
        field,
        label: fieldLabel(field, change.kind),
        before: previous !== undefined && previous !== next ? previous : undefined,
        after: next,
        beforeKey: before && Object.hasOwn(before, field) ? valueLabel(before[field]) : undefined,
        afterKey: valueLabel(value),
        afterItems: changeItems(field, value, change.kind, firstRelease),
      });
    }
  } else if (!remove) {
    const previous = change.current_value ?? current;
    fields.push({
      field: change.field,
      label: fieldLabel(change.field, change.kind),
      before: previous,
      after: change.proposed_value,
      beforeKey: valueLabel(previous),
      afterKey: valueLabel(change.proposed_value),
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
    warnings,
    notices: noticesFor(change.kind, change.field),
  };
}

/** Consequences worth spelling out on a card that simple field rows cannot carry. */
function noticesFor(kind: string, action: string) {
  return kind === "mcp_publish" && action === "publish" ? ["assistantChat.notice.mcpPublish"] : [];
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
