import { describe, expect, it } from "vitest";
import {
  collectSecrets,
  dictionaryAfter,
  isVisibleField,
  mapAssistantDiff,
  readCurrentDiffField,
  secretLabel,
} from "../assistantDiff";

const change = {
  kind: "metric",
  target_name: "First pass yield",
  field: "aliases",
  proposed_value: "FPY",
  reason: "Use the standard abbreviation",
};

describe("assistant proposal diffs", () => {
  it("renders a create proposal as one row per field and hides machine references", () => {
    const result = mapAssistantDiff({
      kind: "subject_create",
      target_name: "销售分析",
      field: "create",
      proposed_value: JSON.stringify({
        name: "销售分析",
        description: "按月汇总销售额",
        datasource_id: "ds-1",
        table_ids: ["t-1", "t-2"],
      }),
      reason: "新建主题",
    });
    expect(result).toMatchObject({
      kind: "subject_create",
      target: "销售分析",
      action: "create",
      remove: false,
      fields: [
        { field: "name", label: "common.name", after: "销售分析" },
        { field: "description", label: "common.description", after: "按月汇总销售额" },
        { field: "table_ids", label: undefined, after: "t-1, t-2" },
      ],
    });
  });

  it("keeps an unknown field name as its own label and never shows id suffixes", () => {
    const result = mapAssistantDiff({
      kind: "datasource_create",
      target_name: "warehouse",
      field: "create",
      proposed_value: JSON.stringify({ host: "db.internal", port: 5432, subject_id: "s-1" }),
      reason: "",
    });
    expect(result.fields.map(({ field }) => field)).toEqual(["host", "port"]);
    expect(result.fields.map(({ label }) => label)).toEqual([undefined, undefined]);
    expect(isVisibleField("concept_id")).toBe(false);
    expect(isVisibleField("code")).toBe(true);
  });

  it("marks delete proposals so the card can say what will be removed", () => {
    const result = mapAssistantDiff({
      kind: "term_delete",
      target_name: "一次通过率",
      field: "delete",
      proposed_value: "DELETE",
      reason: "",
    });
    expect(result.remove).toBe(true);
    expect(result.fields).toEqual([]);
  });

  it("maps the target and a localized field with its before and after values", () => {
    expect(mapAssistantDiff({ ...change, current_value: "Yield" })).toMatchObject({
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

  it("labels each secret kind and asks for nothing when a proposal has none", () => {
    expect(secretLabel("api_key")).toBe("assistantChat.secret.api_key");
    expect(secretLabel("database_password")).toBe("assistantChat.secret.database_password");
    expect(secretLabel(null)).toBeNull();
    expect(secretLabel(undefined)).toBeNull();
  });

  it("sends only the non-empty secrets, keyed by proposal id", () => {
    expect(collectSecrets(["a", "b", "c"], { a: " sk-1 ", b: "", c: "hunter2" })).toEqual({
      a: " sk-1 ",
      c: "hunter2",
    });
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
