import { describe, expect, it } from "vitest";
import { activeWorkspaceEntry, workspaceCurrent, workspaceNavigation } from "./workspaceNavigation";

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
      "mcpServices",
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
});
