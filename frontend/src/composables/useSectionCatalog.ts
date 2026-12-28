import { computed, ref, watch, type Ref } from "vue";
import { useRoute, useRouter } from "vue-router";
import {
  maxCatalogPage,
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

  function submitSearch(onRepeat?: () => void) {
    const q = keyword.value.trim();
    keyword.value = q;
    if (onRepeat && q === filters.value.q && filters.value.page === 1) {
      onRepeat();
      return;
    }
    void navigate({ ...filters.value, q, page: 1 });
  }

  function clearSearch(onRepeat?: () => void) {
    keyword.value = "";
    if (onRepeat || filters.value.q || filters.value.page !== 1) submitSearch(onRepeat);
  }

  function changePage(page: number, replace = false) {
    void navigate({ ...filters.value, page }, replace);
  }

  function changeSize(size: number) {
    void navigate({ ...filters.value, size, page: 1 });
  }

  /** Only a settled, successful server response can correct an out-of-range page. */
  function serverPagination(
    data: Ref<{ total: number } | undefined>,
    fetching: Ref<boolean>,
    failed: Ref<boolean>,
  ) {
    const total = computed(() => data.value?.total ?? 0);
    const lastPage = computed(() => maxCatalogPage(total.value, filters.value.size));
    const invalidPage = computed(() => Boolean(data.value && filters.value.page > lastPage.value));

    watch(
      [invalidPage, lastPage, fetching, failed],
      ([invalid, page, busy, error]) => {
        if (invalid && !busy && !error) changePage(page, true);
      },
      { immediate: true },
    );

    return {
      total: computed(() => (invalidPage.value ? 0 : total.value)),
      correctingPage: computed(() => invalidPage.value && !failed.value),
      changePage: (page: number) => {
        if (!fetching.value && !invalidPage.value && page !== filters.value.page) changePage(page);
      },
      changeSize: (size: number) => {
        if (!fetching.value && size !== filters.value.size) changeSize(size);
      },
    };
  }

  return { filters, keyword, submitSearch, clearSearch, changePage, changeSize, serverPagination };
}
