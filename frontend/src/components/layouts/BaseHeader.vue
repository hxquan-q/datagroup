<script lang="ts" setup>
import { computed, inject } from "vue";
import { BookOpen, ChevronDown, Globe2, KeyRound, LogOut, Moon, Sparkles, Sun } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import { useRoute } from "vue-router";
import { Avatar, AvatarFallback } from "~/components/ui/avatar";
import { Button } from "~/components/ui/button";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuRadioGroup,
  DropdownMenuRadioItem,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from "~/components/ui/dropdown-menu";
import { confirmLeavingWorkspace } from "~/composables/useWorkspaceRoute";
import { isDark, toggleDark } from "~/composables/dark";
import { workspaceBreadcrumbs } from "~/composables/workspaceBreadcrumbs";
import { type AppLang, setI18nLanguage } from "~/plugins/i18n";
import { useAuthStore } from "~/stores/auth";
import { activeWorkspaceEntry } from "./workspaceNavigation";

defineProps<{
  mobileNavigation: boolean;
  rail: boolean;
  assistantAvailable: boolean;
  assistantOpen: boolean;
  contentPaused: boolean;
}>();
defineEmits<{ toggleAssistant: [] }>();

const { t, locale } = useI18n();
const auth = useAuthStore();
const route = useRoute();
const breadcrumbs = inject(workspaceBreadcrumbs);
const docs = computed(() => (locale.value === "en" ? "/docs/en/" : "/docs/"));
const localeLabel = computed(() => (locale.value === "zh" ? "中文" : "EN"));
const userDisplayName = computed(
  () => auth.user?.display_name || auth.user?.name || t("layout.header.accountMenu"),
);
const active = computed(() => activeWorkspaceEntry(route.path));
const appVersion = __APP_VERSION__;
async function signOut() {
  if (await confirmLeavingWorkspace()) auth.logout();
}
function setLanguage(value: AppLang) {
  return setI18nLanguage(value);
}
</script>

<template>
  <header class="app-header" :class="{ 'header-is-rail': rail }">
    <div class="header-brand-region">
      <slot name="navigation-trigger" />
      <RouterLink to="/" class="brand-lockup" :aria-label="t('layout.header.brand')">
        <img src="/xiaoai.svg" alt="" class="brand-mark" />
        <span class="brand-name">{{ t("layout.header.brand") }}</span>
      </RouterLink>
    </div>

    <div id="workspace-title" class="header-context" :inert="contentPaused || undefined">
      <WorkspaceBreadcrumbs v-if="breadcrumbs?.length" :items="breadcrumbs" />
      <span v-else-if="active" class="header-location">{{ t(`layout.side.${active.key}`) }}</span>
    </div>

    <div class="header-actions" role="group" :aria-label="t('layout.header.toolbar')">
      <Button
        v-if="assistantAvailable"
        id="assistant-dock-trigger"
        type="button"
        variant="ghost"
        size="icon"
        :aria-label="t('assistantChat.platformTitle')"
        :title="`${t('assistantChat.platformTitle')} (⌘/Ctrl+K)`"
        :aria-expanded="assistantOpen"
        :aria-controls="assistantOpen ? 'platform-assistant' : undefined"
        aria-keyshortcuts="Meta+K Control+K"
        @click="$emit('toggleAssistant')"
      >
        <Sparkles :size="17" :stroke-width="1.75" aria-hidden="true" />
      </Button>
      <Button
        type="button"
        variant="ghost"
        size="icon"
        :title="t('layout.header.theme')"
        :aria-label="t('layout.header.theme')"
        :aria-pressed="isDark"
        @click="toggleDark()"
      >
        <Sun v-if="isDark" :size="17" :stroke-width="1.75" aria-hidden="true" />
        <Moon v-else :size="17" :stroke-width="1.75" aria-hidden="true" />
      </Button>
      <DropdownMenu>
        <DropdownMenuTrigger as-child>
          <Button
            type="button"
            variant="ghost"
            size="sm"
            class="language-control"
            :aria-label="t('layout.header.language')"
          >
            <Globe2 :size="16" :stroke-width="1.75" aria-hidden="true" />
            {{ localeLabel }}
          </Button>
        </DropdownMenuTrigger>
        <DropdownMenuContent align="end">
          <DropdownMenuRadioGroup
            :model-value="locale"
            @update:model-value="setLanguage($event as AppLang)"
          >
            <DropdownMenuRadioItem value="en">English</DropdownMenuRadioItem>
            <DropdownMenuRadioItem value="zh">中文</DropdownMenuRadioItem>
          </DropdownMenuRadioGroup>
        </DropdownMenuContent>
      </DropdownMenu>

      <Button
        v-if="!mobileNavigation || !auth.isLoggedIn"
        as-child
        variant="ghost"
        size="icon"
        :aria-label="t('layout.header.help')"
        :title="t('layout.header.help')"
      >
        <a :href="docs" target="_blank" rel="noopener noreferrer">
          <BookOpen :size="17" :stroke-width="1.75" aria-hidden="true" />
        </a>
      </Button>
      <DropdownMenu v-if="auth.isLoggedIn">
        <DropdownMenuTrigger as-child>
          <Button
            type="button"
            variant="ghost"
            class="account-control"
            :aria-label="t('layout.header.accountMenu')"
            :title="userDisplayName"
          >
            <Avatar size="sm" class="header-avatar">
              <AvatarFallback>{{ userDisplayName.slice(0, 1).toUpperCase() }}</AvatarFallback>
            </Avatar>
            <span class="account-name">{{ userDisplayName }}</span>
            <ChevronDown
              :size="13"
              :stroke-width="1.75"
              class="account-chevron"
              aria-hidden="true"
            />
          </Button>
        </DropdownMenuTrigger>
        <DropdownMenuContent align="end" class="header-account-menu">
          <DropdownMenuLabel>
            <span class="header-account-name">{{ userDisplayName }}</span>
            <span class="header-version">v{{ appVersion }}</span>
          </DropdownMenuLabel>
          <DropdownMenuSeparator />
          <DropdownMenuItem v-if="mobileNavigation" as-child>
            <a :href="docs" target="_blank" rel="noopener noreferrer"
              ><BookOpen aria-hidden="true" />{{ t("layout.header.help") }}</a
            >
          </DropdownMenuItem>
          <DropdownMenuItem as-child>
            <RouterLink to="/settings/api-keys"
              ><KeyRound aria-hidden="true" />{{ t("apiKeys.title") }}</RouterLink
            >
          </DropdownMenuItem>
          <DropdownMenuItem @select="signOut"
            ><LogOut aria-hidden="true" />{{ t("auth.logout") }}</DropdownMenuItem
          >
        </DropdownMenuContent>
      </DropdownMenu>
      <Button v-else as-child size="sm">
        <RouterLink to="/login">{{ t("auth.login") }}</RouterLink>
      </Button>
    </div>
  </header>
</template>

<style scoped>
.app-header {
  position: relative;
  z-index: 20;
  display: grid;
  min-height: var(--console-topbar-size);
  grid-template-columns: var(--console-sidebar-size) minmax(0, 1fr) auto;
  flex: 0 0 auto;
  align-items: center;
  border-block-end: 1px solid var(--stroke-default);
  background: var(--xiaoai-header-bg);
  transition: grid-template-columns var(--xiaoai-motion);
}
.header-brand-region {
  display: flex;
  min-width: 0;
  align-self: stretch;
  align-items: center;
  gap: 4px;
  border-inline-end: 1px solid var(--stroke-default);
  background: var(--xiaoai-side-bg);
  padding-inline: 16px 8px;
}
.brand-lockup {
  display: inline-flex;
  min-width: 0;
  min-height: 36px;
  align-items: center;
  gap: 8px;
  border-radius: var(--radius-control);
  color: var(--ink-heading);
  text-decoration: none;
}
.brand-lockup:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: 2px;
}
.brand-mark {
  width: 24px;
  height: 24px;
  flex-shrink: 0;
}
.brand-name {
  overflow: hidden;
  font-size: var(--font-size-body);
  font-weight: 600;
  letter-spacing: 0.01em;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.header-context {
  display: flex;
  min-width: 0;
  align-items: center;
  padding-inline: var(--workspace-gutter) 8px;
}
.header-context :deep(nav) {
  width: 100%;
  min-width: 0;
}
.header-location {
  color: var(--ink-secondary);
  font-size: var(--font-size-body);
  font-weight: 600;
}
.header-location:not(:only-child) {
  display: none;
}
.header-actions {
  display: flex;
  align-items: center;
  gap: 4px;
  padding-inline: 8px var(--workspace-gutter);
}
.header-actions .account-control {
  max-width: 170px;
  height: 36px;
  gap: 6px;
  padding-inline: 4px 8px;
  margin-inline-start: 4px;
}
.header-avatar {
  width: 27px;
  height: 27px;
  font-weight: 600;
}
.account-name,
.header-account-name {
  display: block;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.account-chevron {
  flex: none;
}
.header-account-menu {
  max-width: min(264px, calc(100vw - 24px));
}
.header-version {
  display: block;
  margin-top: 2px;
  color: var(--ink-secondary);
  font-family: var(--font-mono);
  font-size: var(--font-size-support);
  font-weight: 400;
}
.header-is-rail .header-brand-region {
  justify-content: center;
  padding-inline: 0;
}
.header-is-rail .brand-name {
  display: none;
}
.app-shell:has([data-docked-history]) .header-brand-region {
  justify-content: flex-start;
  padding-inline: 20px;
}
.app-shell:has([data-docked-history]) .brand-name {
  display: block;
}
@media (prefers-reduced-motion: reduce) {
  .app-header {
    transition: none;
  }
}
@media (width < 1100px) {
  .account-name {
    display: none;
  }
}
@media (width < 768px) {
  .app-header {
    grid-template-columns: minmax(0, 1fr) auto;
  }
  .header-brand-region {
    padding-inline: 6px 0;
    border-inline-end: 0;
    background: transparent;
  }
  .header-context,
  .language-control svg,
  .account-chevron {
    display: none;
  }
  .header-actions {
    gap: 0;
    padding-inline: 2px 6px;
  }
  .header-actions button,
  .header-actions a {
    min-height: 40px;
    min-width: 40px;
  }
  .header-actions .account-control {
    margin-inline-start: 0;
    padding-inline: 4px;
  }
}
@media (width < 360px) {
  .brand-name {
    display: none;
  }
}
</style>
