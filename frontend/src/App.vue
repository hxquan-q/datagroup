<script setup lang="ts">
import { useMediaQuery } from "@vueuse/core";
import { computed, nextTick, provide, ref, shallowRef, watch } from "vue";
import { useRoute } from "vue-router";
import { useI18n } from "vue-i18n";
import elementEn from "element-plus/es/locale/lang/en";
import elementZhCn from "element-plus/es/locale/lang/zh-cn";
import AssistantDock from "~/components/assistant/AssistantDock.vue";
import BaseHeader from "~/components/layouts/BaseHeader.vue";
import BaseSide from "~/components/layouts/BaseSide.vue";
import ConfirmDialogHost from "~/components/common/ConfirmDialogHost.vue";
import { Toaster } from "~/components/ui/sonner";
import { isDark } from "~/composables/dark";
import { useSystemStore } from "~/stores/system";
import { useAuthStore } from "~/stores/auth";
import { workspaceBreadcrumbs } from "~/composables/workspaceBreadcrumbs";
import { responsiveTable as vResponsiveTable } from "~/composables/responsiveTable";
import { useAssistantDock } from "~/composables/useAssistantDock";

const systemStore = useSystemStore();
const authStore = useAuthStore();
const route = useRoute();
const { t, locale } = useI18n();
const elementLocale = computed(() => (locale.value === "zh" ? elementZhCn : elementEn));

const isAuthPage = computed(() => route.path === "/login");
// Ask Data is a standalone workspace: no console navigation and no platform assistant dock.
const isAskDataPage = computed(() => route.path === "/chat");
const assistantAvailable = computed(
  () => authStore.isLoggedIn && !isAuthPage.value && !isAskDataPage.value,
);
const dock = useAssistantDock(assistantAvailable);
const isPhone = useMediaQuery("(width < 768px)");
const navigationOpen = ref(false);
const mainRef = ref<HTMLElement>();
provide(workspaceBreadcrumbs, shallowRef([]));

watch(
  () => route.path,
  async () => {
    navigationOpen.value = false;
    await nextTick();
    mainRef.value?.scrollTo({ top: 0 });
  },
);

watch(isPhone, () => (navigationOpen.value = false));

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
  <el-config-provider namespace="ep" :locale="elementLocale">
    <a href="#main-content" class="skip-link">{{ t("common.skipToContent") }}</a>
    <template v-if="isAuthPage">
      <RouterView />
    </template>
    <template v-else>
      <div v-responsive-table class="app-shell">
        <BaseHeader
          :mobile-navigation="isPhone && !isAskDataPage"
          :navigation-open="navigationOpen"
          :assistant-available="assistantAvailable"
          :assistant-open="dock.open.value"
          @open-navigation="navigationOpen = true"
          @toggle-assistant="dock.toggle"
        />
        <div class="app-body">
          <el-drawer
            v-if="isPhone && !isAskDataPage"
            v-model="navigationOpen"
            class="mobile-navigation"
            :title="t('layout.side.workspace')"
            direction="ltr"
            size="min(320px, 88vw)"
            append-to-body
          >
            <BaseSide drawer @navigate="navigationOpen = false" />
          </el-drawer>
          <BaseSide v-else-if="!isAskDataPage" />
          <main id="main-content" ref="mainRef" tabindex="-1" class="app-main">
            <RouterView :key="'id' in route.params ? route.params.id : ''" />
          </main>
          <AssistantDock
            v-if="assistantAvailable"
            v-model:open="dock.open.value"
            :mobile="dock.mobile.value"
            :width="dock.width.value"
            :max-width="dock.limit.value"
            @resize="dock.resize"
          />
        </div>
      </div>
    </template>
    <Toaster :theme="isDark ? 'dark' : 'light'" position="top-center" close-button rich-colors />
    <ConfirmDialogHost />
  </el-config-provider>
</template>

<style>
.app-shell {
  display: flex;
  height: 100dvh;
  flex-direction: column;
  background: var(--xiaoai-canvas);
}

.app-body {
  display: flex;
  flex: 1;
  min-height: 0;
  overflow: hidden;
}

.mobile-navigation .ep-drawer__body {
  padding: 0;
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
