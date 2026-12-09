import { describe, expect, it } from "vitest";
import { maxCatalogPage } from "../catalog-query";
import { mcpDirectoryQuery, readMcpDirectoryQuery } from "../mcp-directory";

describe("MCP directory route", () => {
  it("round-trips search, status, edit scope and pagination", () => {
    const filters = readMcpDirectoryQuery({
      q: "  factory QA ",
      status: "PUBLISHED",
      page: "3",
      size: "20",
      manage: "1",
    });
    expect(filters).toEqual({
      q: "factory QA",
      status: "PUBLISHED",
      manage: true,
      page: 3,
      size: 20,
    });
    expect(mcpDirectoryQuery(filters)).toEqual({
      q: "factory QA",
      status: "PUBLISHED",
      manage: "1",
      page: "3",
      size: "20",
    });
  });

  it("rejects non-server status, duplicate selectors and out-of-range pagination", () => {
    const filters = readMcpDirectoryQuery({
      q: ["one", "two"],
      status: "published",
      manage: ["1", "1"],
      page: "2147483648",
      size: "3",
    });
    expect(filters).toEqual({ q: "", status: "", manage: false, page: 1, size: 10 });
    expect(mcpDirectoryQuery(filters)).toEqual({
      q: undefined,
      status: undefined,
      manage: undefined,
      page: undefined,
      size: undefined,
    });
    expect(readMcpDirectoryQuery({ page: "1e3", size: "5e1" })).toMatchObject({
      page: 1,
      size: 10,
    });
  });

  it("keeps the last valid page after the total shrinks", () => {
    expect(maxCatalogPage(0, 10)).toBe(1);
    expect(maxCatalogPage(11, 10)).toBe(2);
    expect(maxCatalogPage(10, 10)).toBe(1);
  });
});
