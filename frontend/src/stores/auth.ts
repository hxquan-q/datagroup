import { defineStore } from "pinia";
import { computed, ref } from "vue";
import { login as apiLogin, me } from "~/api/auth";
import { normalizeError, notifyError } from "~/api/error";
import { i18n } from "~/plugins/i18n";
import type { User } from "~/api/types";
import { useRouter } from "vue-router";
import { queryClient } from "~/plugins/query";

export const useAuthStore = defineStore("auth", () => {
  const router = useRouter();

  const token = ref<string | null>(localStorage.getItem("access_token"));
  const user = ref<User | null>(null);
  const loading = ref(false);
  let pendingUser: Promise<boolean> | null = null;

  const isLoggedIn = computed(() => !!token.value);
  const isAdmin = computed(() => user.value?.role === "ADMIN");
  async function login(name: string, password: string) {
    loading.value = true;
    try {
      const resp = await apiLogin("local", name, password);
      queryClient.clear();
      token.value = resp.token;
      localStorage.setItem("access_token", resp.token);
      await fetchUser();
      router.push("/");
    } finally {
      loading.value = false;
    }
  }

  /**
   * Loads the signed-in account once; concurrent callers share one request. A 401 ends the
   * session. Any other failure keeps it and is reported unless the caller asked for quiet.
   */
  async function fetchUser(options: { quiet?: boolean } = {}): Promise<boolean> {
    if (!token.value) return false;
    if (user.value) return true;
    pendingUser ??= (async () => {
      try {
        user.value = await me();
        return true;
      } catch (error) {
        if (normalizeError(error).status === 401) logout();
        else if (!options.quiet) notifyError(error, i18n.global.t("common.loadFailed"));
        return false;
      }
    })().finally(() => {
      pendingUser = null;
    });
    return pendingUser;
  }

  /** Stores the token a password change returned and clears the pending-change flag. */
  function applyPasswordChange(nextToken: string) {
    token.value = nextToken;
    localStorage.setItem("access_token", nextToken);
    if (user.value) user.value = { ...user.value, password_change_required: false };
  }

  function logout(redirectPath = "/login") {
    queryClient.clear();
    token.value = null;
    user.value = null;
    localStorage.removeItem("access_token");
    router.push(redirectPath);
  }

  return {
    token,
    user,
    loading,
    isLoggedIn,
    isAdmin,
    login,
    fetchUser,
    applyPasswordChange,
    logout,
  };
});
