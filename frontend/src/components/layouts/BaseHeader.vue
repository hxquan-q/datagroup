<script lang="ts" setup>
import { isDark, toggleDark } from "~/composables/dark";
import { BookOpen, KeyRound, LogOut, Menu, Moon, Sparkles, Sun } from "@lucide/vue";
import { computed, inject } from "vue";
import { useI18n } from "vue-i18n";
import { useRoute, useRouter } from "vue-router";
import { type AppLang, setI18nLanguage } from "~/plugins/i18n";
import { useAuthStore } from "~/stores/auth";
import { useAssistantPanelStore } from "~/stores/assistant";
import { workspaceBreadcrumbs } from "~/composables/workspaceBreadcrumbs";

const { t, locale } = useI18n();
const authStore = useAuthStore();
const assistantPanel = useAssistantPanelStore();
const router = useRouter();
const route = useRoute();
const breadcrumbs = inject(workspaceBreadcrumbs);

const showAssistantToggle = computed(() => authStore.isLoggedIn && route.path !== "/chat");

const localeLabel = computed(() => (locale.value === "zh" ? "中文" : "EN"));
const userDisplayName = computed(() => authStore.user?.display_name || authStore.user?.name || "");
const appVersion = __APP_VERSION__;
interface Props {
  mobileNavigation: boolean;
  navigationOpen: boolean;
}

interface Emits {
  (e: "openNavigation"): void;
}

defineProps<Props>();
defineEmits<Emits>();

async function changeLocale(lang: AppLang) {
  await setI18nLanguage(lang);
}

function handleCommand(command: string) {
  if (command === "logout") {
    authStore.logout();
  } else if (command === "api-keys") {
    router.push("/settings/api-keys");
  } else if (command === "help") {
    goToDocs();
  }
}

function goToDocs() {
  const target = locale.value === "en" ? "/docs/en/" : "/docs/";
  window.open(target, "_blank");
}
</script>

<template>
  <header class="app-header">
    <button
      v-if="mobileNavigation"
      type="button"
      class="header-icon-button"
      :aria-label="t('layout.side.openNavigation')"
      :title="t('layout.side.openNavigation')"
      :aria-expanded="navigationOpen"
      aria-haspopup="dialog"
      @click="$emit('openNavigation')"
    >
      <Menu :size="20" />
    </button>
    <RouterLink to="/" class="brand-lockup" aria-label="XIAOAI">
      <span class="brand-mark">
        <img src="/xiaoai.svg" alt="" class="size-7 object-contain" />
      </span>
      <span class="brand-copy">
        <span class="brand-name">{{ t("layout.header.brand") }}</span>
        <span class="brand-tagline">{{ t("home.brandTagline") }}</span>
      </span>
      <span class="version-badge">v{{ appVersion }}</span>
    </RouterLink>

    <nav
      v-if="breadcrumbs?.length"
      class="header-breadcrumbs"
      :aria-label="t('common.breadcrumbs')"
    >
      <el-breadcrumb separator="/">
        <el-breadcrumb-item v-for="(item, index) in breadcrumbs" :key="index" :to="item.to">
          <span class="header-crumb" :title="item.label">{{ item.label }}</span>
        </el-breadcrumb-item>
      </el-breadcrumb>
    </nav>

    <div class="header-actions">
      <button
        v-if="showAssistantToggle"
        type="button"
        class="header-icon-button"
        :class="{ 'header-icon-button--active': assistantPanel.isOpen }"
        :title="t('assistantChat.toggle')"
        :aria-label="t('assistantChat.toggle')"
        :aria-pressed="assistantPanel.isOpen"
        @click="assistantPanel.toggle()"
      >
        <Sparkles :size="17" />
      </button>

      <button
        type="button"
        class="header-icon-button"
        :title="t('layout.header.theme')"
        :aria-label="t('layout.header.theme')"
        @click="toggleDark()"
      >
        <Sun v-if="isDark" :size="17" />
        <Moon v-else :size="17" />
      </button>

      <el-dropdown trigger="click" @command="(cmd: AppLang) => changeLocale(cmd)">
        <button type="button" class="header-text-button" :aria-label="localeLabel">
          {{ localeLabel }}
        </button>
        <template #dropdown>
          <el-dropdown-menu>
            <el-dropdown-item command="en">English</el-dropdown-item>
            <el-dropdown-item command="zh">中文</el-dropdown-item>
          </el-dropdown-menu>
        </template>
      </el-dropdown>

      <button
        type="button"
        class="header-icon-button header-help"
        :title="t('layout.header.help')"
        :aria-label="t('layout.header.help')"
        @click="goToDocs"
      >
        <BookOpen :size="17" />
      </button>

      <el-dropdown v-if="authStore.isLoggedIn" trigger="click" @command="handleCommand">
        <button type="button" class="user-trigger" :aria-label="userDisplayName">
          <el-avatar :size="28" class="user-avatar">
            {{ userDisplayName.charAt(0).toUpperCase() }}
          </el-avatar>
          <span class="user-name">{{ userDisplayName }}</span>
        </button>
        <template #dropdown>
          <el-dropdown-menu>
            <el-dropdown-item v-if="mobileNavigation" command="help">
              <el-icon><BookOpen :size="15" /></el-icon>
              <span>{{ t("layout.header.help") }}</span>
            </el-dropdown-item>
            <el-dropdown-item command="api-keys">
              <el-icon><KeyRound :size="15" /></el-icon>
              <span>{{ t("apiKeys.title") }}</span>
            </el-dropdown-item>
            <el-dropdown-item command="logout">
              <el-icon><LogOut :size="15" /></el-icon>
              <span>{{ t("auth.logout") }}</span>
            </el-dropdown-item>
          </el-dropdown-menu>
        </template>
      </el-dropdown>
      <RouterLink v-else to="/login" class="login-link">
        <el-button type="primary" size="small">{{ t("auth.login") }}</el-button>
      </RouterLink>
    </div>
  </header>
</template>

<style scoped>
.app-header {
  height: 44px;
  flex: 0 0 auto;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 24px;
  padding: 0 20px 0 18px;
  border-bottom: 1px solid var(--xiaoai-header-border);
  background: var(--xiaoai-header-bg);
  position: relative;
  z-index: 20;
}

.brand-lockup {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
  color: var(--ep-text-color-primary);
  text-decoration: none;
}

.brand-mark {
  width: 38px;
  height: 38px;
  display: grid;
  place-items: center;
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
  border: 1px solid var(--stroke-default);
}

.brand-copy {
  display: flex;
  flex-direction: column;
  line-height: 1.1;
  min-width: 0;
}

.brand-name {
  font-size: 15px;
  font-weight: 760;
  letter-spacing: 0.02em;
}

.brand-tagline {
  margin-top: 3px;
  max-width: 160px;
  overflow: hidden;
  color: var(--ep-text-color-secondary);
  font-size: 11px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.version-badge {
  margin-left: 2px;
  padding: 3px 6px;
  border: 1px solid var(--ep-border-color-lighter);
  border-radius: var(--radius-control);
  background: var(--ep-fill-color-light);
  color: var(--ep-text-color-secondary);
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 10px;
  line-height: 1;
}

.header-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.header-icon-button,
.header-text-button,
.user-trigger {
  border: 1px solid transparent;
  background: transparent;
  color: var(--ep-text-color-regular);
  cursor: pointer;
  transition: all 160ms ease;
}

.header-icon-button {
  width: 34px;
  height: 34px;
  display: grid;
  place-items: center;
  border-radius: var(--radius-control);
}

.header-breadcrumbs {
  flex: 1;
  min-width: 0;
  margin: 0 16px;
}
.header-breadcrumbs :deep(.ep-breadcrumb) {
  display: flex;
  flex-wrap: nowrap;
  overflow: hidden;
}
.header-breadcrumbs :deep(.ep-breadcrumb__item) {
  display: flex;
  align-items: center;
  min-width: 0;
}
.header-breadcrumbs :deep(.ep-breadcrumb__inner) {
  min-width: 0;
}
.header-crumb {
  display: block;
  max-width: 176px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
@media (width < 768px) {
  .header-breadcrumbs {
    display: none;
  }
}

.header-text-button {
  height: 34px;
  padding: 0 10px;
  border-radius: var(--radius-control);
  font-size: 13px;
  font-weight: 600;
}

.header-icon-button:hover,
.header-text-button:hover,
.user-trigger:hover {
  border-color: var(--ep-border-color-lighter);
  background: var(--ep-fill-color-light);
  color: var(--ep-text-color-primary);
}

.header-icon-button--active,
.header-icon-button--active:hover {
  border-color: var(--ep-color-primary-light-7);
  background: var(--ep-color-primary-light-9);
  color: var(--ep-color-primary);
}

.header-icon-button:focus-visible,
.header-text-button:focus-visible,
.user-trigger:focus-visible,
.brand-lockup:focus-visible {
  outline: 2px solid var(--ep-color-primary);
  outline-offset: 2px;
}

.user-trigger {
  height: 38px;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 4px 8px 4px 5px;
  border-radius: var(--radius-control);
}

.user-avatar {
  background: var(--surface-subtle);
  color: var(--ink-primary);
  border-radius: var(--radius-control);
  font-size: 12px;
  font-weight: 700;
}

.user-name {
  max-width: 120px;
  overflow: hidden;
  font-size: 13px;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.login-link {
  text-decoration: none;
}

@media (width >= 768px) {
  .brand-mark {
    width: 30px;
    height: 30px;
  }

  .header-icon-button {
    width: 30px;
    height: 30px;
  }
}

@media (width < 768px) {
  .app-header {
    height: 56px;
    gap: 8px;
    padding: 0 12px;
    background: color-mix(in srgb, var(--xiaoai-header-bg) 88%, transparent);
    backdrop-filter: blur(18px);
  }

  .brand-lockup {
    margin-inline-end: auto;
  }

  .brand-mark {
    flex-shrink: 0;
  }

  .header-actions {
    gap: 2px;
  }

  .brand-tagline,
  .version-badge,
  .user-name,
  .header-help {
    display: none;
  }
}
</style>
