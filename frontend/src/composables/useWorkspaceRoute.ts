import { computed, onMounted, onUnmounted, reactive, ref, toRefs, watch, type Ref } from "vue";
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute, useRouter } from "vue-router";
import type {
  LocationQuery,
  LocationQueryRaw,
  RouteLocationNormalized,
  RouteLocationRaw,
} from "vue-router";
import { confirm } from "~/composables/confirm";
import { useI18n } from "vue-i18n";
import type { SectionNavItem } from "~/components/common/SectionNav.vue";

/** The index tab lives at the detail path itself; every other tab is a child segment. */
export const detailTabPath = (base: string, tab: string, indexTab = "basic") =>
  tab === indexTab ? base : `${base}/${tab}`;

export function workspaceListLocation(path: string, query: LocationQuery): RouteLocationRaw {
  return { path, query: { q: query.q, status: query.status, page: query.page, size: query.size } };
}

export function guardDetailNavigation(
  to: Pick<RouteLocationNormalized, "path">,
  from: Pick<RouteLocationNormalized, "path">,
  dirty: boolean,
  confirmDiscard: () => Promise<boolean>,
) {
  return !dirty || to.path === "/login" || to.path === from.path ? true : confirmDiscard();
}

const activeDrafts = new Set<() => boolean | Promise<boolean>>();

/** Sign-out must settle the active editor before the auth store clears its session. */
export async function confirmLeavingWorkspace() {
  for (const check of activeDrafts) if (!(await check())) return false;
  return true;
}

/**
 * Asks before leaving a page with unsaved edits: in-app navigation shows a confirm
 * dialog, closing or reloading the tab shows the browser prompt.
 */
export function useLeaveGuard(dirty: Readonly<Ref<boolean>>) {
  const { t } = useI18n();
  // A navigation started while the dialog is open (a second click, a superseding push)
  // waits on the same answer instead of stacking another dialog.
  let pending: Promise<boolean> | null = null;
  function confirmDiscard() {
    pending ??= confirm({
      title: t("common.unsavedChanges"),
      description: t("common.discardChanges"),
      confirmText: t("common.discard"),
      tone: "danger",
    }).finally(() => {
      pending = null;
    });
    return pending;
  }
  const guard = (to: RouteLocationNormalized, from: RouteLocationNormalized) =>
    guardDetailNavigation(to, from, dirty.value, confirmDiscard);
  onBeforeRouteUpdate(guard);
  onBeforeRouteLeave(guard);

  function onUnload(event: BeforeUnloadEvent) {
    if (!dirty.value) return;
    event.preventDefault();
    event.returnValue = "";
  }
  const check = () => !dirty.value || confirmDiscard();
  onMounted(() => {
    activeDrafts.add(check);
    window.addEventListener("beforeunload", onUnload);
  });
  onUnmounted(() => {
    activeDrafts.delete(check);
    window.removeEventListener("beforeunload", onUnload);
  });
  return check;
}

/** Dirty flag for a form: compares the current value with the snapshot taken by markClean. */
export function useDirtySnapshot(source: () => unknown) {
  const baseline = ref<string | null>(null);
  const dirty = computed(
    () => baseline.value !== null && JSON.stringify(source()) !== baseline.value,
  );
  function markClean() {
    baseline.value = JSON.stringify(source());
  }
  return { dirty, markClean };
}

export function useDetailTabs(
  collection: string,
  options: {
    indexTab: string;
    /** Unsaved edits owned by the detail page itself; child tabs guard their own forms. */
    dirty?: Readonly<Ref<boolean>>;
    discard?: () => void;
  },
) {
  const { indexTab, dirty, discard } = options;
  const route = useRoute();
  const base = computed(() => {
    const id = "id" in route.params ? route.params.id : undefined;
    return `${collection}/${encodeURIComponent(typeof id === "string" ? id : "")}`;
  });
  const tab = computed(() => route.path.split("/").filter(Boolean)[2] ?? indexTab);
  /** A SectionNav link to a tab; the list query rides along so the breadcrumb still returns to the same list page. */
  const section = (key: string, label: string): SectionNavItem => {
    const query: LocationQuery = { ...route.query };
    // Only the usage tab reads `view`; an audit selection stays out of the other tabs.
    if (key !== "stats") delete query.view;
    return {
      key,
      label,
      to: { path: detailTabPath(base.value, key, indexTab), query },
    };
  };
  if (dirty) {
    useLeaveGuard(dirty);
    watch(
      () => route.path,
      () => {
        if (dirty.value) discard?.();
      },
    );
  }

  return { tab, section };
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

type QueryStateValues<T> = { [K in keyof T]: T[K] extends number ? number : string };

/**
 * List state (search, filter, page) kept in query keys named `${prefix}_${field}`, so
 * leaving for an editor page and coming back restores the list. Number fields accept
 * positive integers only; values equal to their default stay out of the URL. Changes
 * made in the same tick are written with one router.replace.
 */
export function useQueryState<T extends Record<string, string | number>>(
  prefix: string,
  defaults: T,
) {
  const route = useRoute();
  const router = useRouter();
  const keyOf = (field: string) => `${prefix}_${field}`;
  const read = (field: string, fallback: string | number) => {
    const raw = route.query[keyOf(field)];
    if (typeof raw !== "string") return fallback;
    if (typeof fallback === "string") return raw;
    const value = Number(raw);
    return Number.isSafeInteger(value) && value > 0 ? value : fallback;
  };
  const state = reactive(
    Object.fromEntries(
      Object.entries(defaults).map(([field, value]) => [field, read(field, value)]),
    ),
  ) as QueryStateValues<T>;
  watch(
    () => ({ ...state }),
    (values) => {
      const query: LocationQueryRaw = { ...route.query };
      let changed = false;
      for (const [field, fallback] of Object.entries(defaults)) {
        const value = values[field as keyof T];
        const next = value === fallback ? undefined : String(value);
        if (route.query[keyOf(field)] !== next) changed = true;
        query[keyOf(field)] = next;
      }
      // An unchanged query would still start a navigation and could cancel a pending push.
      if (changed) void router.replace({ query });
    },
  );
  return toRefs(state);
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
