import { afterEach, describe, expect, it, vi } from "vitest";
import {
  MCP_OVERVIEW_ANCHORS,
  focusMcpOverviewDestination,
  mcpOverviewGuide,
  mcpOverviewLocation,
} from "../mcp-overview-destinations";
import { isMcpServicePublished } from "../mcp-service-status";

const confirmed = {
  read: "ready",
  status: "PUBLISHED",
  hasEndpoint: true,
} as const;

describe("MCP overview destinations", () => {
  afterEach(() => vi.unstubAllGlobals());
  it("does not infer status based on old metadata during a read", () => {
    for (const read of ["loading", "failed"] as const) {
      expect(mcpOverviewGuide({ ...confirmed, read }).destinations).toEqual([]);
    }
    expect(mcpOverviewGuide({ ...confirmed, status: "UNKNOWN" }).destinations).toEqual([]);
  });

  it("separates client setup, saved draft review and recorded history", () => {
    expect(mcpOverviewGuide(confirmed).destinations).toEqual(["connection", "check", "history"]);
    expect(mcpOverviewGuide({ ...confirmed, status: "DRAFT" }).destinations).toEqual(["check"]);
    expect(mcpOverviewGuide({ ...confirmed, status: "DISABLED" }).destinations).toEqual([
      "history",
      "check",
    ]);
  });

  it("treats published status alone as a live service", () => {
    expect(isMcpServicePublished("PUBLISHED")).toBe(true);
    for (const status of ["DRAFT", "DISABLED", "UNKNOWN", null, undefined]) {
      expect(isMcpServicePublished(status)).toBe(false);
    }
    expect(mcpOverviewGuide(confirmed)).toEqual({
      note: "published",
      destinations: ["connection", "check", "history"],
    });
  });

  it("holds back client setup when the endpoint is not confirmed", () => {
    expect(mcpOverviewGuide({ ...confirmed, hasEndpoint: false })).toEqual({
      note: "publishedUnconfirmed",
      destinations: ["check", "history"],
    });
    expect(mcpOverviewGuide({ ...confirmed, status: "DISABLED" }).destinations).toEqual([
      "history",
      "check",
    ]);
  });

  it("uses fixed anchors on the current service and keeps the originating filters", () => {
    const query = { q: "manufacturing", page: "3" };
    for (const [destination, hash] of Object.entries(MCP_OVERVIEW_ANCHORS)) {
      const edge = destination as keyof typeof MCP_OVERVIEW_ANCHORS;
      expect(mcpOverviewLocation("fixture/id", edge, query)).toEqual({
        path: `/mcp-services/fixture%2Fid${edge === "connection" ? "/connect" : "/version"}`,
        query,
        hash: "#" + hash,
      });
    }
  });

  it("focuses the panel itself when a deep link target renders no heading", () => {
    const calls: string[] = [];
    const panel = {
      tabIndex: 0,
      querySelector: () => null,
      focus: () => calls.push("panel.focus"),
      scrollIntoView: () => calls.push("panel.scroll"),
    };
    vi.stubGlobal("document", {
      getElementById: (id: string) => (id === MCP_OVERVIEW_ANCHORS.connection ? panel : null),
    });

    focusMcpOverviewDestination("#" + MCP_OVERVIEW_ANCHORS.connection, ["connection"]);

    expect(panel.tabIndex).toBe(-1);
    expect(calls).toEqual(["panel.focus", "panel.scroll"]);
  });

  it("focuses the first heading inside the panel when one is rendered", () => {
    const calls: string[] = [];
    const heading = {
      tabIndex: 0,
      focus: () => calls.push("heading.focus"),
      scrollIntoView: () => calls.push("heading.scroll"),
    };
    const panel = {
      querySelector: () => heading,
      focus: () => calls.push("panel.focus"),
      scrollIntoView: () => calls.push("panel.scroll"),
    };
    vi.stubGlobal("document", { getElementById: () => panel });

    focusMcpOverviewDestination("#" + MCP_OVERVIEW_ANCHORS.connection, ["connection"]);

    expect(heading.tabIndex).toBe(-1);
    expect(calls).toEqual(["heading.focus", "heading.scroll"]);
  });
});
