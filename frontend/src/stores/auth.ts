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

  const isLoggedIn = computed(() => !!token.value);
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

  /** A 401 ends the session; any other failure keeps it and is reported once. */
  async function fetchUser() {
    if (!token.value) return;
    try {
      user.value = await me();
    } catch (error) {
      if (normalizeError(error).status === 401) logout();
      else notifyError(error, i18n.global.t("common.loadFailed"));
    }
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
    login,
    fetchUser,
    logout,
  };
});
