import { describe, expect, it } from "vitest";
import { returnToMcpRelease, scopedQualityLocation } from "../mcp-release-quality-route";

describe("service release quality navigation", () => {
  it("binds a confirmed case to the selected subject while clearing unrelated quality filters", () => {
    const result = scopedQualityLocation(
      "ops-service",
      "returns",
      {
        mcp_q: "operations",
        case_selected: "old",
        case_status: "PASS",
      },
      { id: "current" },
    );
    expect(result.path).toBe("/subjects/returns/validation");
    expect(result.query).toMatchObject({
      mcp_q: "operations",
      case_selected: "current",
      case_status: undefined,
      quality_from: "mcp-release",
      mcp_release_service: "ops-service",
      mcp_release_subject: "returns",
    });
  });

  it("returns to a fixed internal path and keeps the service's scope selection, never a requested URL", () => {
    expect(
      returnToMcpRelease("returns", {
        mcp_q: "ops",
        case_selected: "target",
        quality_from: "mcp-release",
        mcp_release_service: "correct",
        mcp_release_subject: "returns",
      }),
    ).toEqual({
      path: "/mcp-services/correct/version",
      hash: "#mcp-release-preflight",
      query: { mcp_q: "ops", mcp_release_subject: "returns" },
    });
    expect(
      returnToMcpRelease("different", {
        quality_from: "mcp-release",
        mcp_release_service: "correct",
        mcp_release_subject: "returns",
      }),
    ).toBeUndefined();
    expect(
      returnToMcpRelease("returns", {
        quality_from: "mcp-release",
        mcp_release_service: "https://example.invalid",
        mcp_release_subject: "returns",
      }),
    ).toBeUndefined();
  });
});
