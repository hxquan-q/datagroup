import type { App } from "vue";
import { START_LOCATION, type RouteLocationNormalized, type Router } from "vue-router";
import { tryOnScopeDispose } from "@vueuse/core";
import { toast } from "vue-sonner";
import { i18n } from "~/plugins/i18n";

const tabWork = new Set<() => boolean>();

/** Declares work that exists only in this tab, so recovery asks before a page load discards it. */
export function useTabWork(exists: () => boolean): void {
  tabWork.add(exists);
  tryOnScopeDispose(() => tabWork.delete(exists));
}

const serverResponds = () =>
  fetch("/index.html", { cache: "no-store" }).then(
    (response) => response.ok,
    () => false,
  );

/**
 * Recovers from pages and components whose scripts cannot be loaded. A deployment replaces
 * these scripts, so a tab opened earlier only gets them back by loading the page again.
 * Navigation has already passed its unsaved-changes guard and opens the target from the server;
 * tab-only work and components inside the current page leave the moment of the refresh to the user.
 */
export function setupLazyLoadRecovery(app: App, router: Router): void {
  const failedLoads = new WeakSet<Error>();
  window.addEventListener("vite:preloadError", (event) => failedLoads.add(event.payload));

  let requestedPath = "";
  router.beforeEach((to) => {
    requestedPath = to.path;
  });

  async function recover(navigation?: Record<"to" | "from", RouteLocationNormalized>) {
    const { t } = i18n.global;
    const reachable = await serverResponds();
    // The user has already asked for another page.
    if (navigation && ![navigation.to.path, navigation.from.path].includes(requestedPath)) return;
    if (!reachable) {
      const message = t("error.network");
      toast.error(message, { id: message, duration: 4500 });
      return;
    }
    const open = () => {
      // The notice can outlast the page it was shown on; from another page it refreshes that one.
      if (navigation && router.currentRoute.value.path === navigation.from.path)
        window.location.assign(navigation.to.fullPath);
      else window.location.reload();
    };
    const losesWork = [...tabWork].some((exists) => exists());
    if (navigation && !losesWork) {
      open();
      return;
    }
    const message = t("error.pageLoadFailed");
    toast.error(message, {
      id: message,
      duration: Infinity,
      description: losesWork ? t("error.refreshClearsInput") : undefined,
      action: { label: t("error.refreshPage"), onClick: open },
    });
  }

  router.onError((error, to, from) => {
    console.error(error);
    // Vue reports the error again when a click handler returns the navigation promise.
    if (!failedLoads.delete(error)) return;
    // A page that fails right after loading would fail again, so only later navigation reloads.
    void recover(from === START_LOCATION ? undefined : { to, from });
  });

  app.config.errorHandler = (error) => {
    console.error(error);
    if (failedLoads.has(error as Error)) void recover();
  };
}
