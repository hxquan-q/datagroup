<script setup lang="ts">
import { useEventBus, useLocalStorage, useMediaQuery } from "@vueuse/core";
import { computed, defineAsyncComponent, nextTick, provide, ref, shallowRef, watch } from "vue";
import { Menu } from "@lucide/vue";
import { useRoute } from "vue-router";
import { useI18n } from "vue-i18n";
import elementEn from "element-plus/es/locale/lang/en";
import elementZhCn from "element-plus/es/locale/lang/zh-cn";
import AppShell from "~/components/layouts/AppShell.vue";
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
import { useIdlePrefetch } from "~/composables/useIdlePrefetch";
import {
  assistantDockLaunch,
  type AssistantDockLaunchPayload,
  useAssistantDock,
} from "~/composables/useAssistantDock";

const systemStore = useSystemStore();
const authStore = useAuthStore();
useIdlePrefetch();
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
const AssistantDock = defineAsyncComponent(
  () => import("~/components/assistant/AssistantDock.vue"),
);
const dockMounted = ref(dock.open.value);
const dockInstance = shallowRef<object | null>(null);
let bufferedLaunch: AssistantDockLaunchPayload | undefined;
watch(
  () => dock.open.value,
  (opened) => {
    if (opened) dockMounted.value = true;
  },
);
const dockLaunchBus = useEventBus<AssistantDockLaunchPayload>(assistantDockLaunch);
dockLaunchBus.on((payload) => {
  if (!assistantAvailable.value) return;
  // Buffer the latest launch until the lazy dock instance has registered its own listener.
  if (!dockInstance.value) bufferedLaunch = payload;
  dock.open.value = true;
});
watch(
  dockInstance,
  (instance) => {
    if (!instance || !bufferedLaunch) return;
    const payload = bufferedLaunch;
    bufferedLaunch = undefined;
    // Only deliver if the dock is still open and available when mounting finishes.
    if (!assistantAvailable.value || !dock.open.value) return;
    dockLaunchBus.emit(payload);
  },
  { flush: "post" },
);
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
const shell = ref<InstanceType<typeof AppShell>>();
provide(workspaceBreadcrumbs, shallowRef([]));

watch(
  () => route.path,
  async () => {
    navigationOpen.value = false;
    assistantReading.value = false;
    await nextTick();
    // An explicit hash inside a workspace moves its own target after it renders.
    shell.value?.resetContent({ preserveAnchor: Boolean(route.hash) });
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
      <AppShell ref="shell" :rail="rail" :content-paused="assistantOwnsContent">
        <template #header>
          <Sheet v-model:open="navigationOpen">
            <BaseHeader
              :mobile-navigation="isPhone"
              :rail="rail"
              :assistant-available="assistantAvailable"
              :assistant-open="dock.open.value"
              :content-paused="assistantOwnsContent"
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
        </template>
        <template #navigation>
          <BaseSide
            v-if="!isPhone"
            :rail="rail"
            :can-collapse="canCollapse"
            :collapsed="collapsed"
            @toggle="collapsed = !collapsed"
          />
        </template>
        <RouterView :key="'id' in route.params ? route.params.id : ''" />
        <template #auxiliary>
          <AssistantDock
            v-if="assistantAvailable && dockMounted"
            ref="dockInstance"
            v-model:open="dock.open.value"
            v-model:reading="assistantReading"
            :mobile="dock.mobile.value"
            :width="dock.width.value"
            :max-width="dock.limit.value"
            @resize="dock.resize"
          />
        </template>
      </AppShell>
    </template>
    <Toaster :theme="isDark ? 'dark' : 'light'" position="top-center" close-button rich-colors />
    <ConfirmDialogHost />
  </el-config-provider>
</template>
