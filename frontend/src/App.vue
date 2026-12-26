<script setup lang="ts">
import { useEventBus, useMediaQuery } from "@vueuse/core";
import { computed, defineAsyncComponent, nextTick, provide, ref, shallowRef, watch } from "vue";
import { Menu } from "@lucide/vue";
import { useRoute, useRouter } from "vue-router";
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
import { useModalOpen } from "~/composables/useModalOpen";
import {
  assistantDockLaunch,
  type AssistantDockLaunchPayload,
  useAssistantDock,
} from "~/composables/useAssistantDock";

const systemStore = useSystemStore();
const authStore = useAuthStore();
useIdlePrefetch();
const route = useRoute();
const router = useRouter();
const { t, locale } = useI18n();
const elementLocale = computed(() => (locale.value === "zh" ? elementZhCn : elementEn));

const isAuthPage = computed(() => route.path === "/login" || route.path === "/change-password");
// Ask Data has its own conversation, so the platform assistant dock stays closed there.
const isAskDataPage = computed(() => route.path === "/chat");
const assistantAvailable = computed(
  () => authStore.isLoggedIn && authStore.isAdmin && !isAuthPage.value && !isAskDataPage.value,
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
const modalOpen = useModalOpen();
// A dialog's close control sits in the top-right corner on phones. While any dialog is on screen,
// leave the right 92px free: at 600px a 512px dialog ends 44px from the edge, so its 24px close
// control starts 84px from the right edge.
const toastMobileOffset = computed(() =>
  modalOpen.value
    ? { top: "calc(var(--console-topbar-size) + 12px)", left: 16, right: 92 }
    : { top: "calc(var(--console-topbar-size) + 12px)" },
);
const shell = ref<InstanceType<typeof AppShell>>();
provide(workspaceBreadcrumbs, shallowRef([]));

// The shell mounts before the first route resolves, so the mobile navigation drawer can be open
// when the initial navigation arrives. Its path change resets content without dismissing the
// drawer; later navigations dismiss it.
const initialNavigationPending = ref(route.matched.length === 0 && route.fullPath === "/");
// route.matched stays empty until the initial navigation resolves, and the first route view
// clears the flag after it renders. A direct `/` load never changes route.path, so this watcher
// also closes the initial-navigation window for it.
watch(
  () => route.matched.length,
  (matched) => {
    if (matched > 0) initialNavigationPending.value = false;
  },
  { flush: "post" },
);
// True once the initial navigation ended without reaching a route. The next successful navigation
// is its retry, which can keep the same path, so no path change closes the drawer for it.
const initialNavigationAbandoned = ref(false);
// A guard that cancels the initial navigation or a route component that fails to load leaves the
// router at the start location, so no route view renders to clear the flag. Navigation failures
// finish the window as well; redirects are settled by the navigation to their target.
const settleInitialNavigation = () => {
  if (route.matched.length !== 0 || !initialNavigationPending.value) return;
  initialNavigationPending.value = false;
  initialNavigationAbandoned.value = true;
};
router.afterEach((_to, _from, failure) => {
  if (failure) {
    settleInitialNavigation();
    return;
  }
  if (initialNavigationAbandoned.value) {
    initialNavigationAbandoned.value = false;
    navigationOpen.value = false;
  }
});
router.onError(settleInitialNavigation);

watch(
  () => route.path,
  async () => {
    if (initialNavigationPending.value) initialNavigationPending.value = false;
    else navigationOpen.value = false;
    assistantReading.value = false;
    await nextTick();
    // An explicit hash inside a workspace moves its own target after it renders.
    shell.value?.resetContent({ preserveAnchor: Boolean(route.hash) });
  },
);

watch(isPhone, () => (navigationOpen.value = false));

// Auth pages and accounts that still have to change their password do not request system
// configuration: the shell is absent there and the request would fail until the change is done.
watch(
  [() => authStore.isLoggedIn, () => authStore.user, isAuthPage],
  ([loggedIn, user, authPage]) => {
    if (loggedIn && user && !user.password_change_required && !authPage) {
      systemStore.loadConfig();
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
      <AppShell ref="shell" :content-paused="assistantOwnsContent">
        <template #header>
          <Sheet v-model:open="navigationOpen">
            <BaseHeader
              :mobile-navigation="isPhone"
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
          <BaseSide v-if="!isPhone" />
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
    <Toaster
      :theme="isDark ? 'dark' : 'light'"
      :class="modalOpen ? 'toast-clear-dialog' : undefined"
      position="top-center"
      :mobile-offset="toastMobileOffset"
      close-button
      rich-colors
    />
    <ConfirmDialogHost />
  </el-config-provider>
</template>
