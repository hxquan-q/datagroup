import { computed, ref, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import {
  readSimpleCatalogQuery,
  simpleCatalogQuery,
  type SimpleCatalogQuery,
} from "~/utils/catalog-query";

/** Keeps one section's applied search and pagination in browser history. */
export function useSectionCatalog(prefix = "") {
  const route = useRoute();
  const router = useRouter();
  const key = (field: string) => (prefix ? prefix + "_" + field : field);
  const filters = computed(() =>
    readSimpleCatalogQuery({
      q: route.query[key("q")] ?? null,
      page: route.query[key("page")] ?? null,
      size: route.query[key("size")] ?? null,
    }),
  );
  const keyword = ref(filters.value.q);
  watch(
    () => filters.value.q,
    (q) => {
      keyword.value = q;
    },
  );
  function navigate(next: SimpleCatalogQuery, replace = false) {
    const { q, page, size } = simpleCatalogQuery(next);
    const target = {
      path: route.path,
      hash: route.hash,
      query: { ...route.query, [key("q")]: q, [key("page")]: page, [key("size")]: size },
    };
    return replace ? router.replace(target) : router.push(target);
  }
  return { filters, keyword, navigate };
}
