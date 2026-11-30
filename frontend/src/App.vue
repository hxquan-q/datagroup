<script setup lang="ts">
import { computed, nextTick, provide, ref, shallowRef, watch } from "vue";
import { useRoute } from "vue-router";
import { useI18n } from "vue-i18n";
import FloatingAssistant from "~/components/assistant/FloatingAssistant.vue";
import BaseHeader from "~/components/layouts/BaseHeader.vue";
import BaseSide from "~/components/layouts/BaseSide.vue";
import { useSystemStore } from "~/stores/system";
import { useAuthStore } from "~/stores/auth";
import { workspaceBreadcrumbs } from "~/composables/workspaceBreadcrumbs";

const systemStore = useSystemStore();
const authStore = useAuthStore();
const route = useRoute();
const { t } = useI18n();

const isAuthPage = computed(() => route.path === "/login");
const mainRef = ref<HTMLElement>();
provide(workspaceBreadcrumbs, shallowRef([]));

watch(
  () => route.path,
  async () => {
    await nextTick();
    mainRef.value?.scrollTo({ top: 0 });
  },
);

watch(
  () => authStore.isLoggedIn,
  (loggedIn) => {
    if (loggedIn) {
      systemStore.loadConfig();
      authStore.fetchUser();
    }
  },
  { immediate: true },
);
</script>

<template>
  <el-config-provider namespace="ep">
    <a href="#main-content" class="skip-link">{{ t("common.skipToContent") }}</a>
    <template v-if="isAuthPage">
      <RouterView />
    </template>
    <template v-else>
      <div class="app-shell">
        <BaseHeader />
        <div class="app-body">
          <BaseSide />
          <main id="main-content" ref="mainRef" tabindex="-1" class="app-main">
            <RouterView :key="'id' in route.params ? route.params.id : ''" />
          </main>
          <FloatingAssistant v-if="authStore.isLoggedIn" />
        </div>
      </div>
    </template>
  </el-config-provider>
</template>

<style>
.app-shell {
  min-height: 100vh;
  background: var(--xiaoai-canvas);
}

.app-body {
  display: flex;
  height: calc(100vh - 64px);
  min-height: 0;
  overflow: hidden;
}

@media (max-width: 768px) {
  .app-body {
    flex-direction: column;
  }
}

.app-main {
  flex: 1;
  min-width: 0;
  min-height: 0;
  overflow-y: auto;
  overflow-x: hidden;
  background: var(--xiaoai-canvas);
  outline: none;
}

html.dark .app-main {
  background: var(--xiaoai-canvas);
}
</style>
