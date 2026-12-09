import type { LocationQuery, LocationQueryRaw } from "vue-router";

export const SOURCE_PAGE_SIZES = [10, 20, 50, 100] as const;

export function readSourceCatalogQuery(query: LocationQuery) {
  const one = (value: LocationQuery[string]) => (typeof value === "string" ? value : "");
  const positive = (value: string, fallback: number) => {
    const number = Number(value);
    return /^\d+$/.test(value) && Number.isSafeInteger(number) && number > 0 ? number : fallback;
  };
  const size = positive(one(query.size), 10);
  return {
    q: one(query.q).trim(),
    page: positive(one(query.page), 1),
    size: SOURCE_PAGE_SIZES.some((entry) => entry === size) ? size : 10,
  };
}
export type SourceCatalogQuery = ReturnType<typeof readSourceCatalogQuery>;

export function sourceCatalogQuery(value: SourceCatalogQuery): LocationQueryRaw {
  return {
    q: value.q || undefined,
    page: value.page === 1 ? undefined : String(value.page),
    size: value.size === 10 ? undefined : String(value.size),
  };
}

export const maxSourcePage = (total: number, pageSize: number) =>
  Math.max(1, Math.ceil(total / pageSize));
