<script lang="ts" setup>
import { computed } from "vue";
import {
  Database,
  Layers,
  LayoutDashboard,
  MessageSquareText,
  PlugZap,
  Settings,
  Users,
} from "@lucide/vue";
import { useI18n } from "vue-i18n";
import { useRoute } from "vue-router";
import { Separator } from "~/components/ui/separator";
import { useAuthStore } from "~/stores/auth";
import { settingsNavigation, workspaceCurrent, workspaceNavigation } from "./workspaceNavigation";

withDefaults(defineProps<{ drawer?: boolean }>(), { drawer: false });
const emit = defineEmits<{ navigate: [] }>();
const { t } = useI18n();
const route = useRoute();
const auth = useAuthStore();
const icons = {
  askData: MessageSquareText,
  overview: LayoutDashboard,
  dataSources: Database,
  subjects: Layers,
  mcpServices: PlugZap,
  people: Users,
  settings: Settings,
};

const groups = computed(() =>
  workspaceNavigation.map(({ key, entries }) => ({
    key,
    label: t(`layout.side.groups.${key}`),
    items: entries.map((item) => ({
      ...item,
      // An active Ask Data link retains its current conversation and unsent input.
      to:
        item.path === "/chat" && workspaceCurrent(route.path, item.path)
          ? route.fullPath
          : item.path,
      label: t(`layout.side.${item.key}`),
      disabled: Boolean(item.admin) && Boolean(auth.user) && !auth.isAdmin,
    })),
  })),
);
const current = (path: string) => workspaceCurrent(route.path, path);
</script>

<template>
  <el-aside
    class="app-sidebar"
    :class="{ 'is-drawer': drawer }"
    :width="drawer ? '100%' : 'var(--console-sidebar-size)'"
  >
    <nav class="sidebar-navigation" :aria-label="t('layout.side.workspace')">
      <el-scrollbar
        native
        noresize
        class="sidebar-scroll"
        wrap-class="primary-navigation-scroll-body"
        view-class="sidebar-groups"
      >
        <div
          v-for="group in groups"
          :key="group.key"
          class="sidebar-group"
          role="group"
          :aria-label="group.label"
        >
          <p class="sidebar-caption" aria-hidden="true">{{ group.label }}</p>
          <ul class="sidebar-links">
            <li v-for="item in group.items" :key="item.path">
              <span
                v-if="item.disabled"
                class="sidebar-link is-disabled"
                aria-disabled="true"
                :aria-label="item.label"
                :title="item.label"
              >
                <component
                  :is="icons[item.key]"
                  :size="16"
                  :stroke-width="1.75"
                  aria-hidden="true"
                />
                <span class="sidebar-label">{{ item.label }}</span>
              </span>
              <RouterLink
                v-else
                :to="item.to"
                class="sidebar-link"
                :data-current="current(item.path)"
                :aria-current="current(item.path)"
                :aria-label="item.label"
                @click="emit('navigate')"
              >
                <component
                  :is="icons[item.key]"
                  :size="16"
                  :stroke-width="1.75"
                  aria-hidden="true"
                />
                <span class="sidebar-label">{{ item.label }}</span>
              </RouterLink>
            </li>
          </ul>
        </div>
      </el-scrollbar>

      <div class="sidebar-footer">
        <Separator />
        <RouterLink
          :to="settingsNavigation.path"
          class="sidebar-link"
          :data-current="current(settingsNavigation.path)"
          :aria-current="current(settingsNavigation.path)"
          :aria-label="t('layout.side.settings')"
          @click="emit('navigate')"
        >
          <Settings :size="16" :stroke-width="1.75" aria-hidden="true" />
          <span class="sidebar-label">{{ t("layout.side.settings") }}</span>
        </RouterLink>
      </div>
    </nav>
  </el-aside>
</template>

<style scoped>
.app-sidebar.ep-aside {
  display: flex;
  flex: 0 0 auto;
  min-height: 0;
  flex-direction: column;
  border-inline-end: 1px solid var(--stroke-default);
  background: var(--xiaoai-side-bg);
  color: var(--ink-secondary);
  overflow: clip;
}
.sidebar-navigation {
  display: flex;
  min-height: 0;
  flex: 1 1 0;
  flex-direction: column;
  gap: 8px;
  padding: 12px 10px;
}
.sidebar-scroll {
  flex: 1 1 0;
  min-block-size: 0;
}
.sidebar-scroll :deep(.primary-navigation-scroll-body) {
  overflow: hidden auto;
  overscroll-behavior-y: contain;
}
.sidebar-scroll :deep(.sidebar-groups) {
  display: flex;
  flex-direction: column;
  gap: 16px;
  padding: 2px;
}
.sidebar-group {
  flex: 0 0 auto;
  min-width: 0;
}
.sidebar-caption {
  padding: 4px 10px 6px;
  color: var(--ink-muted);
  font-size: var(--font-size-support);
  font-weight: 500;
}
.sidebar-links {
  display: grid;
  gap: 2px;
}
.sidebar-link {
  position: relative;
  display: flex;
  min-width: 0;
  min-height: 36px;
  align-items: center;
  gap: 10px;
  padding-inline: 10px;
  border-radius: var(--radius-control);
  color: var(--ink-secondary);
  text-decoration: none;
  transition:
    background-color var(--xiaoai-motion),
    color var(--xiaoai-motion);
}
.sidebar-link :deep(svg) {
  flex-shrink: 0;
}
.sidebar-link:hover {
  background: var(--nav-hover);
  color: var(--ink-primary);
}
.sidebar-link.is-disabled,
.sidebar-link.is-disabled:hover {
  background: none;
  color: var(--ink-secondary);
  cursor: not-allowed;
  opacity: 0.42;
}
.sidebar-link[data-current] {
  background: var(--brand-soft);
  color: var(--brand-link);
}
.sidebar-link[data-current] :deep(svg) {
  color: var(--brand-link);
}
.sidebar-link[data-current] .sidebar-label {
  font-weight: 600;
}
.sidebar-link:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: -2px;
}
.sidebar-label {
  min-width: 0;
  overflow: hidden;
  font-size: var(--font-size-body);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.sidebar-footer {
  display: grid;
  flex-shrink: 0;
  gap: 2px;
  margin-block-start: auto;
}
.app-sidebar.is-drawer {
  width: 100%;
  height: auto;
  flex: 1 1 0;
  border: 0;
}
.is-drawer .sidebar-navigation {
  padding: 4px 12px max(12px, env(safe-area-inset-bottom));
}
.is-drawer .sidebar-link {
  min-height: 44px;
}
</style>
