import type { AssistantProposal } from "~/api/assistantChat";
import type { AssistantDraftItem } from "~/api/assistant";

export type ReviewProposal = Omit<AssistantProposal, "change"> & {
  change: Omit<AssistantProposal["change"], "kind"> & {
    kind: AssistantProposal["change"]["kind"] | "column";
  };
};

const fieldLabels: Record<string, string> = {
  aliases: "common.aliases",
  description: "common.description",
  grain: "metric.grain",
  time_field: "metric.timeField",
  numerator_expression: "metric.numeratorExpression",
  denominator_expression: "metric.denominatorExpression",
  first_pass_dedup: "metric.firstPassDedup",
};

const ontologyFields: Record<string, string> = {
  code: "ontology.code",
  name: "common.name",
  definition: "ontology.definition",
  synonyms: "ontology.synonyms",
  table_id: "ontology.mappedTable",
  primary_key_column: "ontology.primaryKey",
  display_column: "ontology.displayColumn",
  from_concept_id: "ontology.from",
  to_concept_id: "ontology.to",
  cardinality: "ontology.cardinality",
  table_relation_id: "ontology.physicalRelation",
};

function ontologyValues(raw?: string | null): Record<string, unknown> {
  if (!raw || raw === "DELETE") return {};
  try {
    return JSON.parse(raw) ?? {};
  } catch {
    return {};
  }
}

function showValue(value: unknown) {
  return Array.isArray(value) ? value.join(", ") : typeof value === "string" ? value : "";
}

export function mapAssistantDiff(change: ReviewProposal["change"], current?: string) {
  if (change.kind.startsWith("concept_")) {
    const before = ontologyValues(change.current_value);
    const after = ontologyValues(change.proposed_value);
    return {
      kind: change.kind.startsWith("concept_relation_") ? "conceptRelation" : "concept",
      target: change.target_name,
      reason: change.reason,
      action: change.field,
      fields: Object.entries(ontologyFields)
        .filter(([field]) => showValue(before[field]) !== showValue(after[field]))
        .map(([field, label]) => ({
          field,
          label,
          before: change.field === "create" ? undefined : showValue(before[field]),
          after: showValue(after[field]),
        })),
    };
  }
  return {
    kind: change.kind,
    target: change.target_name,
    reason: change.reason,
    fields: [
      {
        field: change.field,
        label: fieldLabels[change.field],
        before: change.current_value ?? current,
        after: change.proposed_value,
      },
    ],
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
