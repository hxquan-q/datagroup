import { describe, expect, it } from "vitest";
import { dictionaryAfter, mapAssistantDiff, readCurrentDiffField } from "../assistantDiff";

const change = {
  kind: "metric" as const,
  target_name: "First pass yield",
  field: "aliases",
  proposed_value: "FPY",
  reason: "Use the standard abbreviation",
};

describe("assistant proposal diffs", () => {
  it("shows concept updates as named field changes instead of raw JSON", () => {
    const result = mapAssistantDiff({
      kind: "concept_update",
      target_name: "Station",
      field: "update",
      current_value: '{"code":"station","name":"Station","display_column":"name"}',
      proposed_value: '{"code":"station","name":"Station","display_column":null}',
      reason: "The display column was removed",
    });
    expect(result).toMatchObject({
      kind: "concept",
      action: "update",
      fields: [
        { field: "display_column", label: "ontology.displayColumn", before: "name", after: "" },
      ],
    });
  });

  it("maps the target and a localized field with its before and after values", () => {
    expect(mapAssistantDiff({ ...change, current_value: "Yield" })).toEqual({
      kind: "metric",
      target: "First pass yield",
      reason: change.reason,
      fields: [{ field: "aliases", label: "common.aliases", before: "Yield", after: "FPY" }],
    });
  });

  it("only falls back to fetched values when the payload omits a before value", () => {
    const current = readCurrentDiffField({ aliases: ["Yield", "First pass"] }, "aliases");
    expect(mapAssistantDiff(change, current).fields[0]?.before).toBe("Yield, First pass");
    expect(mapAssistantDiff({ ...change, current_value: "" }, current).fields[0]?.before).toBe("");
    expect(mapAssistantDiff(change).fields[0]?.before).toBeUndefined();
    expect(readCurrentDiffField({ aliases: { value: "Yield" } }, "aliases")).toBeUndefined();
  });

  it("shows the merged aliases that the dictionary apply API will save", () => {
    expect(
      dictionaryAfter({
        field: "aliases",
        current_value: "Old Name, FPY",
        suggested_value: "FPY, Yield",
      }),
    ).toBe("Old Name, FPY, Yield");
  });
});
