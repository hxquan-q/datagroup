import { describe, expect, it } from "vitest";
import { maxCatalogPage, readSimpleCatalogQuery, simpleCatalogQuery } from "~/utils/catalog-query";

describe("datasource catalog URL", () => {
  it("round-trips a filtered catalog and defaults safely for invalid URL input", () => {
    const filters = readSimpleCatalogQuery({ q: " 质检厂 ", page: "2", size: "20" });
    expect(filters).toEqual({ q: "质检厂", page: 2, size: 20 });
    expect(simpleCatalogQuery(filters)).toEqual({ q: "质检厂", page: "2", size: "20" });
    expect(readSimpleCatalogQuery({ q: ["A", "B"], page: "1e3", size: "211" })).toEqual({
      q: "",
      page: 1,
      size: 10,
    });
  });

  it("keeps the first page for empty results and repairs removed last pages", () => {
    expect(maxCatalogPage(0, 10)).toBe(1);
    expect(maxCatalogPage(11, 10)).toBe(2);
    expect(maxCatalogPage(10, 10)).toBe(1);
    expect(simpleCatalogQuery({ q: "", page: 1, size: 10 })).toEqual({
      q: undefined,
      page: undefined,
      size: undefined,
    });
  });
});
