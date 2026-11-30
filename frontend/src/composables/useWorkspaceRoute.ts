import { computed, onMounted, onUnmounted, watch, type Ref } from "vue";
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute, useRouter } from "vue-router";
import type { LocationQuery, RouteLocationNormalized, RouteLocationRaw } from "vue-router";
import { ElMessageBox } from "element-plus";
import { useI18n } from "vue-i18n";

export const detailTabPath = (base: string, tab: string) =>
  tab === "basic" ? base : `${base}/${tab}`;

export function workspaceListLocation(path: string, query: LocationQuery): RouteLocationRaw {
  return { path, query: { q: query.q, status: query.status, page: query.page, size: query.size } };
}

export function guardDetailNavigation(
  to: Pick<RouteLocationNormalized, "path">,
  from: Pick<RouteLocationNormalized, "path">,
  dirty: boolean,
  confirmDiscard: () => Promise<boolean>,
) {
  return !dirty || to.path === from.path ? true : confirmDiscard();
}

export function useDetailTabs(
  collection: string,
  dirty: Readonly<Ref<boolean>>,
  discard: () => void,
) {
  const route = useRoute();
  const router = useRouter();
  const { t } = useI18n();
  const base = computed(() => {
    const id = "id" in route.params ? route.params.id : undefined;
    return `${collection}/${encodeURIComponent(typeof id === "string" ? id : "")}`;
  });
  const tab = computed({
    get: () => route.path.split("/").filter(Boolean)[2] ?? "basic",
    set: (value: string) => {
      const path = detailTabPath(base.value, value);
      if (path !== route.path) void router.push({ path, query: route.query });
    },
  });
  const guard = (to: RouteLocationNormalized, from: RouteLocationNormalized) =>
    guardDetailNavigation(to, from, dirty.value, () =>
      ElMessageBox.confirm(t("common.discardChanges"), t("common.unsavedChanges"), {
        type: "warning",
        confirmButtonText: t("common.discard"),
        cancelButtonText: t("common.cancel"),
      }).then(
        () => true,
        () => false,
      ),
    );
  onBeforeRouteUpdate(guard);
  onBeforeRouteLeave(guard);
  watch(
    () => route.path,
    () => {
      if (dirty.value) discard();
    },
  );

  function onUnload(event: BeforeUnloadEvent) {
    if (!dirty.value) return;
    event.preventDefault();
    event.returnValue = "";
  }
  onMounted(() => window.addEventListener("beforeunload", onUnload));
  onUnmounted(() => window.removeEventListener("beforeunload", onUnload));

  return tab;
}

export function useQueryField(key: string) {
  const route = useRoute();
  const router = useRouter();
  return computed({
    get: () => {
      const value = route.query[key];
      return typeof value === "string" ? value : "";
    },
    set: (value: string) => {
      void router.replace({
        query: {
          ...route.query,
          [key]: value || undefined,
        },
      });
    },
  });
}

export function useListRoute() {
  const route = useRoute();
  const router = useRouter();
  const pageNumber = Number(route.query.page);
  const size = Number(route.query.size);
  const initial = {
    keyword: typeof route.query.q === "string" ? route.query.q : "",
    status: typeof route.query.status === "string" ? route.query.status : "",
    page: Number.isSafeInteger(pageNumber) && pageNumber > 0 ? pageNumber : 1,
    size: [10, 20, 50, 100].includes(size) ? size : 10,
  };
  const query = (keyword: string, page: number, size: number, status = "") => ({
    q: keyword.trim() || undefined,
    page: page > 1 ? String(page) : undefined,
    size: size !== 10 ? String(size) : undefined,
    status: status || undefined,
  });
  return {
    initial,
    sync: (keyword: string, page: number, size: number, status?: string) => {
      void router.replace({ query: query(keyword, page, size, status) });
    },
    toDetail: (path: string, keyword: string, page: number, size: number, status?: string) => ({
      path,
      query: query(keyword, page, size, status),
    }),
  };
}
