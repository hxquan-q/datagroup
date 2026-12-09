import { describe, expect, it } from "vitest";
import { maxSourcePage, readSourceCatalogQuery, sourceCatalogQuery } from "../sourceCatalog";

describe("datasource catalog URL", () => {
  it("round-trips a filtered catalog and defaults safely for invalid URL input", () => {
    const filters = readSourceCatalogQuery({ q: " 质检厂 ", page: "2", size: "20" });
    expect(filters).toEqual({ q: "质检厂", page: 2, size: 20 });
    expect(sourceCatalogQuery(filters)).toEqual({ q: "质检厂", page: "2", size: "20" });
    expect(readSourceCatalogQuery({ q: ["A", "B"], page: "1e3", size: "211" })).toEqual({
      q: "",
      page: 1,
      size: 10,
    });
  });

  it("keeps the first page for empty results and repairs removed last pages", () => {
    expect(maxSourcePage(0, 10)).toBe(1);
    expect(maxSourcePage(11, 10)).toBe(2);
    expect(maxSourcePage(10, 10)).toBe(1);
    expect(sourceCatalogQuery({ q: "", page: 1, size: 10 })).toEqual({
      q: undefined,
      page: undefined,
      size: undefined,
    });
  });
});
