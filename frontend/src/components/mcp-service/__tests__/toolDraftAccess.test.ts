import { describe, expect, it } from "vitest";
import { resolveToolDraftAccess } from "../tool-draft-access";

describe("MCP service draft affordances", () => {
  it("requires a confirmed positive service edit decision", () => {
    expect(resolveToolDraftAccess(true, false, false)).toBe("edit");
    expect(resolveToolDraftAccess(false, false, false)).toBe("view");
  });

  it("never offers edit controls while checking or after a check fails", () => {
    expect(resolveToolDraftAccess(true, true, false)).toBe("checking");
    expect(resolveToolDraftAccess(true, false, true)).toBe("unconfirmed");
    expect(resolveToolDraftAccess(undefined, false, false)).toBe("unconfirmed");
  });
});
