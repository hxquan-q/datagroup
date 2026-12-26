import { onScopeDispose, watch } from "vue";
import { useRouter } from "vue-router";
import { useAuthStore } from "~/stores/auth";

export const DEFAULT_PREFETCH_PATHS = ["/subjects"] as const;
export const ADMIN_PREFETCH_PATHS = ["/datasources", "/mcp-services"] as const;

interface RouteRecordLike {
  components?: Record<string, unknown> | null;
}

export interface RouterLike {
  resolve(location: { path: string }): { matched: readonly RouteRecordLike[] };
}

export interface IdlePrefetchDeps {
  isLoggedIn: () => boolean;
  /** Whether the loaded account is an administrator; null until the account has loaded. */
  isAdmin?: () => boolean | null;
  router: RouterLike;
  schedule: (callback: () => void) => unknown;
  cancel: (handle: unknown) => void;
  paths?: readonly string[];
}

export interface IdlePrefetchController {
  setLoggedIn(loggedIn: boolean): void;
  dispose(): void;
}

/** Starts loading the lazy default-view route component for a path; loader failures stay silent. */
export function prefetchRouteComponent(router: RouterLike, path: string): void {
  const matched = router.resolve({ path }).matched;
  for (let index = matched.length - 1; index >= 0; index -= 1) {
    const component = matched[index]?.components?.default;
    if (component === undefined || component === null) continue;
    if (typeof component === "function") {
      try {
        const loaded = (component as () => unknown)();
        if (loaded && typeof (loaded as Promise<unknown>).catch === "function") {
          void (loaded as Promise<unknown>).catch(() => {});
        }
      } catch {
        // Route loaders are best-effort; navigation reports a broken route itself.
      }
    }
    return;
  }
}

/** Schedules one idle route-code prefetch per login session and cancels it if the session ends first. */
export function createIdlePrefetch(deps: IdlePrefetchDeps): IdlePrefetchController {
  let handle: unknown;
  let scheduled = false;
  let completed = false;

  const cancelScheduled = () => {
    if (!scheduled) return;
    scheduled = false;
    const pendingHandle = handle;
    handle = undefined;
    deps.cancel(pendingHandle);
  };

  const run = () => {
    scheduled = false;
    handle = undefined;
    if (completed || !deps.isLoggedIn()) return;
    const admin = deps.isAdmin ? deps.isAdmin() : false;
    // An account that has not loaded yet could still be an administrator; setLoggedIn schedules again once it has.
    if (admin === null) return;
    completed = true;
    const paths = deps.paths ?? [...DEFAULT_PREFETCH_PATHS, ...(admin ? ADMIN_PREFETCH_PATHS : [])];
    for (const path of paths) prefetchRouteComponent(deps.router, path);
  };

  return {
    setLoggedIn(loggedIn) {
      if (!loggedIn) {
        cancelScheduled();
        completed = false;
        return;
      }
      if (scheduled || completed) return;
      scheduled = true;
      handle = deps.schedule(run);
    },
    dispose() {
      cancelScheduled();
    },
  };
}

const IDLE_TIMEOUT_MS = 3000;
const IDLE_FALLBACK_DELAY_MS = 1500;

function scheduleIdleTask(callback: () => void): unknown {
  if (typeof window === "undefined") return undefined;
  if (typeof window.requestIdleCallback === "function") {
    const id = window.requestIdleCallback(() => callback(), { timeout: IDLE_TIMEOUT_MS });
    return () => window.cancelIdleCallback(id);
  }
  const id = window.setTimeout(callback, IDLE_FALLBACK_DELAY_MS);
  return () => window.clearTimeout(id);
}

function cancelIdleTask(handle: unknown): void {
  if (typeof handle === "function") (handle as () => void)();
}

/** Warms the main directory route bundles while the browser is idle after login. */
export function useIdlePrefetch(): void {
  const authStore = useAuthStore();
  const router = useRouter();

  const controller = createIdlePrefetch({
    isLoggedIn: () => authStore.isLoggedIn,
    isAdmin: () => (authStore.user ? authStore.isAdmin : null),
    router: {
      resolve: (location) => router.resolve({ path: location.path }),
    },
    schedule: scheduleIdleTask,
    cancel: cancelIdleTask,
  });

  watch(
    [() => authStore.isLoggedIn, () => authStore.user],
    ([loggedIn]) => controller.setLoggedIn(loggedIn),
    { immediate: true },
  );
  onScopeDispose(() => controller.dispose());
}
