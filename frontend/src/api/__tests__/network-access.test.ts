import { describe, expect, it, vi } from "vitest";
import { checkMcpConnectivity, saveNetworkAccess } from "../network-access";
import { post, put } from "../http";

vi.mock("../http", () => ({ get: vi.fn(), post: vi.fn(), put: vi.fn() }));

describe("network access API", () => {
  it("sends only the editable settings and restores the fallback with null", async () => {
    const payload = { public_base_url: null, access_scope: "LAN" } as const;
    await saveNetworkAccess(payload);
    expect(put).toHaveBeenCalledWith("/v1/system/network-access", payload);
  });

  it("sends a service code and never sends a probe target URL", async () => {
    await checkMcpConnectivity("production-qa");
    expect(post).toHaveBeenCalledWith("/v1/system/network-access/check/production-qa");
  });
});
