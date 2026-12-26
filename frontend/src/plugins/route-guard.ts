import type { RouteLocationNormalized, Router } from "vue-router";
import { toast } from "vue-sonner";
import { i18n } from "~/plugins/i18n";
import { useAuthStore } from "~/stores/auth";

const publicPaths = ["/login"];
const changePasswordPath = "/change-password";
const accountPath = "/settings/account";

type GuardTarget = Pick<RouteLocationNormalized, "path" | "fullPath" | "meta">;
type GuardRouter = Pick<Router, "replace">;

/** Tells the user their account could not be read and retries the blocked navigation on request. */
function promptAccountRetry(router: GuardRouter, fullPath: string) {
  const { t } = i18n.global;
  const message = t("error.accountLoadFailed");
  toast.error(message, {
    id: message,
    duration: Infinity,
    action: {
      label: t("error.retryLoadAccount"),
      onClick: () => void router.replace(fullPath),
    },
  });
}

/**
 * Decides whether a navigation may proceed. Signed-in users pass the login page; before an
 * admin route is judged, a user that has not been loaded yet (a page reload) is fetched first.
 * A failed user request cancels the navigation instead of treating the user as a regular one.
 * An account flagged for a required password change can only reach the change-password page.
 * The change-password page serves only those accounts; other signed-in users go from it to
 * their account settings.
 */
export function createRouteGuard(router: GuardRouter) {
  return async (to: GuardTarget): Promise<boolean | string> => {
    const auth = useAuthStore();
    if (auth.isLoggedIn && publicPaths.includes(to.path)) {
      return auth.user?.password_change_required ? changePasswordPath : "/";
    }
    if (!auth.isLoggedIn) return publicPaths.includes(to.path) ? true : "/login";
    if (!auth.user) {
      const loaded = await auth.fetchUser({ quiet: true });
      if (!loaded) {
        // A 401 already ended the session and started the navigation to the login page.
        if (auth.isLoggedIn) promptAccountRetry(router, to.fullPath);
        return false;
      }
    }
    const changeRequired = auth.user?.password_change_required === true;
    if (changeRequired && to.path !== changePasswordPath) return changePasswordPath;
    if (!changeRequired && to.path === changePasswordPath) return accountPath;
    if (to.meta.admin === true && !auth.isAdmin) return "/";
    return true;
  };
}

export function installRouteGuard(router: Router) {
  router.beforeEach(createRouteGuard(router));
}
