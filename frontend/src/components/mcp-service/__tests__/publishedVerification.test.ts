import { describe, expect, it } from "vitest";
import { publishedVerification } from "../publishedVerification";

const service = {
  code: "sales_qa-1",
  endpoint_path: "/sales_qa-1/mcp",
  active_version_number: 3,
  status: "PUBLISHED",
};

describe("published verification handoff", () => {
  it.each([
    ["https://data.example.com", "/sales_qa-1/mcp", "https://data.example.com/sales_qa-1/mcp"],
    ["http://[::1]:8085", "/sales_qa-1/mcp", "http://[::1]:8085/sales_qa-1/mcp"],
    [
      "",
      "https://proxy.example.com/team_1/sales_qa-1/mcp",
      "https://proxy.example.com/team_1/sales_qa-1/mcp",
    ],
  ])("pins only the supplied service target, code and published version", (origin, path, url) => {
    expect(publishedVerification({ ...service, endpoint_path: path }, origin)).toEqual({
      state: "ready",
      version: 3,
      command: `python3 datagroup-verify.py --endpoint "${url}" --service sales_qa-1 --version 3`,
    });
  });
  it.each([undefined, 0, -1, 1.5, Infinity, NaN, Number.MAX_SAFE_INTEGER + 1])(
    "withholds the command when the published version is not an exact positive integer: %s",
    (version) => {
      expect(
        publishedVerification({ ...service, active_version_number: version }, "https://db.test"),
      ).toEqual({ state: "needsVersion" });
    },
  );
  it.each(["DRAFT", "DISABLED", "OTHER"])("never generates a command for status %s", (status) => {
    expect(publishedVerification({ ...service, status }, "https://db.test")).toEqual({
      state: "needsEndpoint",
    });
  });
  it.each([
    "https://db.test:0/sales_qa-1/mcp",
    "https://db.test/a/../sales_qa-1/mcp",
    "https://db.test/team%20sales/sales_qa-1/mcp",
    "https://db.test/team;blue/sales_qa-1/mcp",
    "https://db.test/external$team/sales_qa-1/mcp",
    "https://db.test/else/mcp",
    "https://db.test/sales_qa-1/mcp?mode=1",
  ])("does not copy an ambiguous or non-portable target: %s", (endpoint_path) => {
    expect(publishedVerification({ ...service, endpoint_path }, "")).not.toHaveProperty("command");
  });
  it("only authenticates over remote HTTP when explicitly requested", () => {
    const http = { ...service, endpoint_path: "http://db.test/sales_qa-1/mcp" };
    expect(publishedVerification(http, "")).toMatchObject({
      command: expect.stringMatching(/ --probe-only$/),
    });
    expect(publishedVerification(http, "", true)).toMatchObject({
      command: expect.stringMatching(/ --allow-plaintext-http$/),
    });
  });
  it("does not infer origin from the browser location", () => {
    expect(publishedVerification(service, "")).toEqual({ state: "needsEndpoint" });
  });
});
