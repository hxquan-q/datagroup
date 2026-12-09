import type { LocationQuery, LocationQueryRaw } from "vue-router";

export const CATALOG_PAGE_SIZES = [10, 20, 50, 100] as const;

export const singleQueryValue = (value: LocationQuery[string]) =>
  typeof value === "string" ? value : "";

export function readCatalogPagination(query: LocationQuery) {
  const positive = (value: string, fallback: number) => {
    const number = Number(value);
    return /^\d+$/.test(value) && Number.isSafeInteger(number) && number > 0 && number <= 2147483647
      ? number
      : fallback;
  };
  const size = positive(singleQueryValue(query.size), 10);
  return {
    page: positive(singleQueryValue(query.page), 1),
    size: CATALOG_PAGE_SIZES.some((entry) => entry === size) ? size : 10,
  };
}

export const maxCatalogPage = (total: number, pageSize: number) =>
  Math.max(1, Math.ceil(total / pageSize));

export function readSimpleCatalogQuery(query: LocationQuery) {
  return { q: singleQueryValue(query.q).trim(), ...readCatalogPagination(query) };
}

export type SimpleCatalogQuery = ReturnType<typeof readSimpleCatalogQuery>;

export function simpleCatalogQuery(value: SimpleCatalogQuery): LocationQueryRaw {
  return {
    q: value.q || undefined,
    page: value.page === 1 ? undefined : String(value.page),
    size: value.size === 10 ? undefined : String(value.size),
  };
}
