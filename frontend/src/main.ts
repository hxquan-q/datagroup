import { routes } from "vue-router/auto-routes";
import App from "./App.vue";

import "@fontsource-variable/inter";
import "@fontsource-variable/noto-sans-sc";
import "~/styles/index.scss";
import "~/utils/codemirror/editor-theme.css";

import { i18n, setupI18n } from "./plugins/i18n";

// If you want to use ElMessage, import it.
import "element-plus/theme-chalk/src/message.scss";
import "element-plus/theme-chalk/src/message-box.scss";
import "~/styles/tailwind.css";

// if you do not need ssg:
import { createApp } from "vue";
import { ElMessage, ElMessageBox, provideGlobalConfig } from "element-plus";
import { createRouter, createWebHistory } from "vue-router";
import { pinia } from "./stores";
import { setupLazyLoadRecovery } from "~/plugins/lazy-load";
import { setupVueQuery } from "~/plugins/query";
import { useAuthStore } from "~/stores/auth";

const app = createApp(App);

// Message boxes and toasts mount outside App.vue's el-config-provider. Give them the app
// context and the "ep" namespace up front, so their first render already uses console styles.
provideGlobalConfig({ namespace: "ep" }, app, true);
ElMessageBox._context = app._context;
ElMessage._context = app._context;

const router = createRouter({
  history: createWebHistory(),
  routes,
});

const publicPaths = ["/login"];

router.beforeEach((to) => {
  const authStore = useAuthStore();

  if (authStore.isLoggedIn && publicPaths.includes(to.path)) {
    return "/";
  }

  if (!authStore.isLoggedIn && !publicPaths.includes(to.path)) {
    return "/login";
  }

  return true;
});

// Lazy scripts are only replaced in deployed builds; development keeps Vue's component traces.
if (import.meta.env.PROD) setupLazyLoadRecovery(app, router);

app.use(pinia);
setupVueQuery(app);
app.use(router);
app.use(i18n);

await setupI18n();

console.log(
  `%c XIAOAI %c v${__APP_VERSION__} `,
  "padding: 2px 4px; border-radius: 3px 0 0 3px; color: #fff; background: #3b82f6; font-weight: bold;",
  "padding: 2px 4px; border-radius: 0 3px 3px 0; color: #fff; background: #10b981; font-weight: bold;",
);

app.mount("#app");
