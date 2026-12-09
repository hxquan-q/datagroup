import { describe, expect, it } from "vitest";
import type { McpToolVO } from "~/api/mcp-tool";
import { filterDraftTools, readDraftToolActivation } from "../mcp-draft-tool-filter";

const tools: McpToolVO[] = [
  {
    id: "a",
    tool_type: "LIST_TABLES",
    name: "list_tables_and_terms",
    description: "Fixture only",
    enabled: true,
    config: null,
  },
  {
    id: "b",
    tool_type: "PARAMETERIZED_SQL",
    name: "read_inventory",
    title: "Warehouse view",
    description: "Fixture inventory",
    enabled: false,
    config: null,
  },
];

describe("draft tool filters", () => {
  it("matches localized titles, exact technical text and descriptions without case or outer-space sensitivity", () => {
    expect(filterDraftTools(tools, "  ＬＩＳＴ_tables  ", "all")).toEqual([tools[0]]);
    expect(filterDraftTools(tools, "目录专用", "all", () => "目录专用")).toEqual(tools);
    expect(filterDraftTools(tools, "warehouse VIEW", "all")).toEqual([tools[1]]);
    expect(filterDraftTools(tools, "fixture inventory", "all")).toEqual([tools[1]]);
  });

  it("uses the draft boolean and does not invent an activation for an unrecognized query value", () => {
    expect(readDraftToolActivation(["enabled"])).toBe("all");
    expect(readDraftToolActivation("PUBLISHED")).toBe("all");
    expect(filterDraftTools(tools, "Fixture", "disabled")).toEqual([tools[1]]);
    expect(filterDraftTools(tools, "read_inventory", "enabled")).toEqual([]);
  });
});
