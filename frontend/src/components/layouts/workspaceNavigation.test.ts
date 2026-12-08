import { describe, expect, it } from "vitest";
import { activeWorkspaceEntry, workspaceCurrent } from "./workspaceNavigation";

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
    expect(activeWorkspaceEntry("/settings/api-keys")?.key).toBe("settings");
    expect(activeWorkspaceEntry("/login")).toBeUndefined();
  });
});
