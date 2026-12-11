import { describe, expect, it } from "vitest";
import type { LocationQuery } from "vue-router";
import {
  connectionReturnToToolGuide,
  MCP_TOOL_DISCOVERY_ANCHOR,
  toolGuideConnectionLocation,
} from "../mcp-tool-discovery-route";

describe("tool discovery and connection handoff", () => {
  it("returns to the same service with its original tool and directory filters", () => {
    const context = {
      kind: "custom",
      tool_q: "Inventory",
      q: "warehouse",
      status: "PUBLISHED",
      page: "2",
      size: "20",
      manage: "1",
    };
    const handoff = toolGuideConnectionLocation("service 1", {
      ...context,
      tool_guide: "1",
      unused: "unrelated",
    });
    expect(handoff).toEqual({
      path: "/mcp-services/service%201/connect",
      query: { ...context, connection_from: "tool-guide" },
    });
    expect(connectionReturnToToolGuide("service 1", handoff.query)).toEqual({
      path: "/mcp-services/service%201/tools",
      query: { ...context, tool_guide: "1" },
      hash: MCP_TOOL_DISCOVERY_ANCHOR,
    });
  });

  const unrelatedQueries: LocationQuery[] = [
    {},
    { connection_from: "release" },
    { connection_from: ["tool-guide", "other"] },
  ];
  it.each(unrelatedQueries)(
    "does not add a return link from unrelated or ambiguous markers",
    (query) => {
      expect(connectionReturnToToolGuide("fixture", query)).toBeUndefined();
    },
  );

  it("ignores unrelated URL fields and non-scalar filters", () => {
    const location = connectionReturnToToolGuide("same/fixture", {
      connection_from: "tool-guide",
      origin: "https://outside.example.test",
      kind: ["custom", "prebuilt"],
      tool_q: "Inventory",
    });
    expect(location).toEqual({
      path: "/mcp-services/same%2Ffixture/tools",
      query: { tool_q: "Inventory", tool_guide: "1" },
      hash: MCP_TOOL_DISCOVERY_ANCHOR,
    });
  });
});
