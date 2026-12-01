import type { AssistantProposal } from "~/api/assistantChat";
import type { AssistantDraftItem } from "~/api/assistant";

export type ReviewProposal = Omit<AssistantProposal, "change"> & {
  change: Omit<AssistantProposal["change"], "kind"> & { kind: "metric" | "term" | "column" };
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

export function mapAssistantDiff(change: ReviewProposal["change"], current?: string) {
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
