<script setup lang="ts">
import { useLocalStorage, useMediaQuery } from "@vueuse/core";
import {
  computed,
  nextTick,
  provide,
  ref,
  shallowRef,
  watch,
  type ComponentPublicInstance,
} from "vue";
import { Menu } from "@lucide/vue";
import { useRoute } from "vue-router";
import { useI18n } from "vue-i18n";
import elementEn from "element-plus/es/locale/lang/en";
import elementZhCn from "element-plus/es/locale/lang/zh-cn";
import AssistantDock from "~/components/assistant/AssistantDock.vue";
import BaseHeader from "~/components/layouts/BaseHeader.vue";
import BaseSide from "~/components/layouts/BaseSide.vue";
import ConfirmDialogHost from "~/components/common/ConfirmDialogHost.vue";
import { Button } from "~/components/ui/button";
import {
  Sheet,
  SheetContent,
  SheetHeader,
  SheetDescription,
  SheetTitle,
  SheetTrigger,
} from "~/components/ui/sheet";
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
// Ask Data has its own conversation, so the platform assistant dock stays closed there.
const isAskDataPage = computed(() => route.path === "/chat");
const assistantAvailable = computed(
  () => authStore.isLoggedIn && !isAuthPage.value && !isAskDataPage.value,
);
const dock = useAssistantDock(assistantAvailable);
const assistantReading = ref(false);
const assistantOwnsContent = computed(
  () => dock.open.value && (dock.mobile.value || assistantReading.value),
);
watch([dock.open, dock.mobile], () => (assistantReading.value = false));
const isPhone = useMediaQuery("(width < 768px)");
const navigationOpen = ref(false);
const collapsed = useLocalStorage("xiaoai.sidebar.collapsed", false);
const compactDesktop = useMediaQuery("(width < 1280px)");
const rail = computed(
  () => !isPhone.value && (compactDesktop.value || collapsed.value || isAskDataPage.value),
);
const canCollapse = computed(() => !compactDesktop.value && !isAskDataPage.value);
const mainRef = ref<ComponentPublicInstance>();
provide(workspaceBreadcrumbs, shallowRef([]));

watch(
  () => route.path,
  async () => {
    navigationOpen.value = false;
    assistantReading.value = false;
    await nextTick();
    const main = mainRef.value?.$el as HTMLElement | undefined;
    main?.scrollTo({ top: 0 });
    // A section deep link positions its own heading once the target has rendered.
    if (!route.hash) {
      main?.querySelector<HTMLElement>("[data-section-scroll]")?.scrollTo({ top: 0 });
    }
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
    <template v-if="isAuthPage">
      <RouterView />
    </template>
    <template v-else>
      <a
        :href="assistantOwnsContent ? '#platform-assistant-conversation' : '#main-content'"
        class="skip-link"
        >{{ t("common.skipToContent") }}</a
      >
      <el-container
        v-responsive-table
        direction="vertical"
        class="app-shell"
        :class="{ 'console-rail': rail, 'assistant-content-active': assistantOwnsContent }"
      >
        <Sheet v-model:open="navigationOpen">
          <BaseHeader
            :mobile-navigation="isPhone"
            :rail="rail"
            :assistant-available="assistantAvailable"
            :assistant-open="dock.open.value"
            @toggle-assistant="dock.toggle"
          >
            <template #navigation-trigger>
              <SheetTrigger v-if="isPhone" as-child>
                <Button
                  type="button"
                  variant="ghost"
                  size="icon"
                  class="min-h-10 min-w-10"
                  :aria-label="t('layout.side.openNavigation')"
                >
                  <Menu :size="19" :stroke-width="1.75" aria-hidden="true" />
                </Button>
              </SheetTrigger>
            </template>
          </BaseHeader>
          <SheetContent v-if="isPhone" side="left" class="gap-0">
            <SheetHeader class="border-b border-border px-5 pb-3 pt-5">
              <SheetTitle>{{ t("layout.side.workspace") }}</SheetTitle>
              <SheetDescription class="sr-only">{{
                t("layout.side.drawerDescription")
              }}</SheetDescription>
            </SheetHeader>
            <BaseSide drawer @navigate="navigationOpen = false" />
          </SheetContent>
        </Sheet>
        <el-container class="app-body" direction="horizontal">
          <BaseSide
            v-if="!isPhone"
            :rail="rail"
            :can-collapse="canCollapse"
            :collapsed="collapsed"
            @toggle="collapsed = !collapsed"
          />
          <el-main
            id="main-content"
            ref="mainRef"
            tabindex="-1"
            class="app-main"
            :inert="assistantOwnsContent || undefined"
          >
            <RouterView :key="'id' in route.params ? route.params.id : ''" />
          </el-main>
          <AssistantDock
            v-if="assistantAvailable"
            v-model:open="dock.open.value"
            v-model:reading="assistantReading"
            :mobile="dock.mobile.value"
            :width="dock.width.value"
            :max-width="dock.limit.value"
            @resize="dock.resize"
          />
        </el-container>
      </el-container>
    </template>
    <Toaster :theme="isDark ? 'dark' : 'light'" position="top-center" close-button rich-colors />
    <ConfirmDialogHost />
  </el-config-provider>
</template>

<style>
.app-shell {
  --console-sidebar-size: var(--console-sidebar-expanded);
  display: flex;
  height: 100dvh;
  flex-direction: column;
  overflow: clip;
  background: var(--xiaoai-canvas);
}

.app-body {
  display: flex;
  flex: 1;
  min-height: 0;
  overflow: clip;
}

.app-shell.console-rail {
  --console-sidebar-size: var(--console-sidebar-rail);
}

.app-main.ep-main {
  padding: 0;
  flex: 1;
  min-width: 0;
  min-height: 0;
  overflow-y: auto;
  overflow-x: hidden;
  background: var(--xiaoai-canvas);
  outline: none;
}
/* Section workspaces provide their own content lane; the outer landmark never scrolls too. */
.app-main.ep-main:has(> .sectioned-workspace > .section-layout) {
  overflow: clip;
}

/* Keep the current page's position while the assistant is the only active reading pane. */
.assistant-content-active .app-main:not(:has(> .sectioned-workspace > .section-layout)),
.assistant-content-active .section-workspace-content,
.assistant-content-active [data-catalog-content],
.assistant-content-active [data-master-detail-body] {
  overflow-y: hidden;
}
</style>
