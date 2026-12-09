import type { LocationQuery, LocationQueryRaw } from "vue-router";
import { readCatalogPagination, singleQueryValue } from "~/utils/catalog-query";

export { maxCatalogPage as maxSourcePage } from "~/utils/catalog-query";

export function readSourceCatalogQuery(query: LocationQuery) {
  return { q: singleQueryValue(query.q).trim(), ...readCatalogPagination(query) };
}
export type SourceCatalogQuery = ReturnType<typeof readSourceCatalogQuery>;

export function sourceCatalogQuery(value: SourceCatalogQuery): LocationQueryRaw {
  return {
    q: value.q || undefined,
    page: value.page === 1 ? undefined : String(value.page),
    size: value.size === 10 ? undefined : String(value.size),
  };
}
