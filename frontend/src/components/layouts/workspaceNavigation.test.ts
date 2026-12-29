import { describe, expect, it } from "vitest";
import {
  activeWorkspaceEntry,
  visibleWorkspaceNavigation,
  workspaceCurrent,
  workspaceEntryLabelKey,
  workspaceNavigation,
} from "./workspaceNavigation";

describe("workspace navigation", () => {
  it("distinguishes page and descendant semantics", () => {
    expect(workspaceCurrent("/mcp-services", "/mcp-services")).toBe("page");
    expect(workspaceCurrent("/mcp-services/one/releases", "/mcp-services")).toBe("location");
    expect(workspaceCurrent("/mcp-services-v2", "/mcp-services")).toBeUndefined();
    expect(workspaceCurrent("/settings/", "/settings")).toBe("page");
  });

  it("never selects the workbench for all paths and keeps settings a distinct destination", () => {
    expect(activeWorkspaceEntry("/")?.key).toBe("overview");
    expect(activeWorkspaceEntry("/subjects/quality/metrics")?.key).toBe("subjects");
    expect(activeWorkspaceEntry("/people")?.key).toBe("people");
    expect(activeWorkspaceEntry("/settings/account")?.key).toBe("settings");
    expect(activeWorkspaceEntry("/settings/api-keys")?.key).toBe("settings");
    expect(activeWorkspaceEntry("/login")).toBeUndefined();
  });

  it("marks only administrator destinations as admin entries", () => {
    const entries = workspaceNavigation.flatMap((group) => [...group.entries]);
    expect(entries.filter((entry) => entry.admin).map((entry) => entry.key)).toEqual([
      "dataSources",
      "people",
    ]);
    expect(entries.map((entry) => entry.key)).toEqual([
      "askData",
      "overview",
      "dataSources",
      "subjects",
      "mcpServices",
      "people",
    ]);
  });

  it("keeps the full group tree with captions for administrators", () => {
    const groups = visibleWorkspaceNavigation(true);
    expect(groups.map((group) => group.key)).toEqual(["start", "data", "delivery", "manage"]);
    expect(groups.map((group) => group.labelKey)).toEqual([
      "layout.side.groups.start",
      "layout.side.groups.data",
      "layout.side.groups.delivery",
      "layout.side.groups.manage",
    ]);
    expect(groups.map((group) => group.entries.map((entry) => entry.key))).toEqual([
      ["askData", "overview"],
      ["dataSources", "subjects"],
      ["mcpServices"],
      ["people"],
    ]);
  });

  it("gives regular users one uncaptioned group without admin entries", () => {
    const groups = visibleWorkspaceNavigation(false);
    expect(groups).toHaveLength(1);
    expect(groups[0].key).toBe("regular");
    expect(groups[0].labelKey).toBeNull();
    expect(groups[0].entries.map((entry) => entry.key)).toEqual([
      "askData",
      "overview",
      "subjects",
      "mcpServices",
    ]);
    expect(groups[0].entries.map((entry) => entry.path)).toEqual([
      "/chat",
      "/",
      "/subjects",
      "/mcp-services",
    ]);
    expect(groups[0].entries.every((entry) => !entry.admin)).toBe(true);
  });

  it("labels the subject directory by role and keeps other entry labels unchanged", () => {
    expect(workspaceEntryLabelKey({ key: "subjects" }, false)).toBe("layout.side.askableSubjects");
    expect(workspaceEntryLabelKey({ key: "subjects" }, true)).toBe("layout.side.subjects");
    for (const key of ["askData", "overview", "dataSources", "mcpServices", "people", "settings"]) {
      expect(workspaceEntryLabelKey({ key }, false)).toBe(`layout.side.${key}`);
      expect(workspaceEntryLabelKey({ key }, true)).toBe(`layout.side.${key}`);
    }
  });
});
