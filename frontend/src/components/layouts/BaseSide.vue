<script lang="ts" setup>
import { useLocalStorage, useMediaQuery } from "@vueuse/core";
import {
  Database,
  Layers,
  LayoutDashboard,
  MessageSquareText,
  PanelLeftClose,
  PanelLeftOpen,
  PlugZap,
  Settings,
} from "@lucide/vue";
import { useI18n } from "vue-i18n";

const { t } = useI18n();

interface Props {
  drawer?: boolean;
}

interface Emits {
  (e: "navigate"): void;
}

const props = defineProps<Props>();
const emit = defineEmits<Emits>();
const route = useRoute();
const collapsed = useLocalStorage("xiaoai.sidebar.collapsed", false);
const tablet = useMediaQuery("(width < 1280px)");
// Ask Data keeps the rail so its conversation history gets the room.
const askData = computed(() => route.path === "/chat");
const iconRail = computed(
  () => !props.drawer && (tablet.value || collapsed.value || askData.value),
);

const navItems = computed(() => [
  {
    path: "/chat",
    // On Ask Data the link stays on the open conversation, so its unsent draft survives;
    // the New chat button is what starts a fresh one.
    to: askData.value ? route.fullPath : "/chat",
    label: t("layout.side.askData"),
    icon: MessageSquareText,
  },
  {
    path: "/",
    label: t("layout.side.overview"),
    icon: LayoutDashboard,
    exact: true,
  },
  {
    path: "/datasources",
    label: t("layout.side.dataSources"),
    icon: Database,
  },
  {
    path: "/subjects",
    label: t("layout.side.subjects"),
    icon: Layers,
  },
  {
    path: "/mcp-services",
    label: t("layout.side.mcpServices"),
    icon: PlugZap,
  },
]);

const settingsItem = computed(() => ({
  path: "/settings",
  label: t("layout.side.settings"),
  icon: Settings,
}));

function isActive(path: string, exact = false) {
  return exact ? route.path === path : route.path.startsWith(path);
}
</script>

<template>
  <aside class="app-sidebar" :class="{ 'is-collapsed': iconRail, 'is-drawer': drawer }">
    <div class="sidebar-inner">
      <div v-if="!drawer && !iconRail" class="sidebar-caption">
        {{ t("layout.side.workspace") }}
      </div>

      <nav class="sidebar-nav" :aria-label="t('layout.side.workspace')">
        <RouterLink
          v-for="item in navItems"
          :key="item.path"
          :to="item.to ?? item.path"
          class="sidebar-link"
          :class="{ 'is-active': isActive(item.path, item.exact) }"
          :title="iconRail ? item.label : undefined"
          :aria-label="item.label"
          @click="emit('navigate')"
        >
          <span class="sidebar-icon">
            <component :is="item.icon" :size="18" />
          </span>
          <span class="sidebar-label">{{ item.label }}</span>
        </RouterLink>
      </nav>

      <div class="sidebar-footer">
        <RouterLink
          :to="settingsItem.path"
          class="sidebar-link"
          :class="{ 'is-active': isActive(settingsItem.path) }"
          :title="iconRail ? settingsItem.label : undefined"
          :aria-label="settingsItem.label"
          @click="emit('navigate')"
        >
          <span class="sidebar-icon">
            <component :is="settingsItem.icon" :size="18" />
          </span>
          <span class="sidebar-label">{{ settingsItem.label }}</span>
        </RouterLink>

        <button
          v-if="!drawer && !tablet && !askData"
          type="button"
          class="sidebar-collapse"
          :aria-label="collapsed ? t('layout.side.expand') : t('layout.side.collapse')"
          :title="collapsed ? t('layout.side.expand') : t('layout.side.collapse')"
          @click="collapsed = !collapsed"
        >
          <PanelLeftOpen v-if="collapsed" :size="17" />
          <PanelLeftClose v-else :size="17" />
          <span v-if="!collapsed">{{ t("layout.side.collapse") }}</span>
        </button>
      </div>
    </div>
  </aside>
</template>

<style scoped>
.app-sidebar {
  width: 216px;
  flex: 0 0 auto;
  min-height: 0;
  color: var(--xiaoai-side-text);
  background: var(--xiaoai-side-bg);
  border-right: 1px solid var(--xiaoai-side-border);
  transition: width 180ms ease;
}

.app-sidebar.is-collapsed {
  width: 72px;
}

.sidebar-inner {
  height: 100%;
  display: flex;
  flex-direction: column;
  padding: 16px 10px 12px;
}

.sidebar-caption {
  padding: 0 12px 10px;
  color: var(--ink-muted);
  font-size: var(--font-size-support);
  font-weight: 600;
  letter-spacing: 0.08em;
  text-transform: uppercase;
  white-space: nowrap;
}

.sidebar-nav {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.is-collapsed .sidebar-nav {
  overflow-y: auto;
}

.is-collapsed .sidebar-link {
  flex-shrink: 0;
}

.sidebar-link {
  position: relative;
  display: flex;
  min-height: var(--list-row-height);
  align-items: center;
  gap: 10px;
  padding: 0 12px;
  overflow: hidden;
  border: 1px solid transparent;
  border-radius: var(--radius-control);
  color: var(--ink-secondary);
  text-decoration: none;
  transition: all var(--xiaoai-motion);
}

.sidebar-link:hover {
  border-color: transparent;
  background: var(--surface-subtle);
  color: var(--ink-primary);
}

.sidebar-link.is-active {
  border-color: transparent;
  background: var(--surface-subtle);
  color: var(--ink-primary);
  box-shadow: none;
}

.sidebar-icon {
  display: grid;
  width: 28px;
  height: 28px;
  flex: 0 0 auto;
  place-items: center;
  border-radius: var(--radius-pill);
  color: var(--ink-muted);
}

.sidebar-link.is-active .sidebar-icon {
  color: var(--ink-primary);
}

.sidebar-label {
  overflow: hidden;
  font-size: var(--font-size-body);
  font-weight: 500;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.is-collapsed .sidebar-link {
  justify-content: center;
  padding: 0;
}

.is-collapsed .sidebar-label {
  display: none;
}

.sidebar-footer {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-top: auto;
  padding-top: 12px;
}

.sidebar-collapse {
  display: flex;
  min-height: 38px;
  align-items: center;
  justify-content: center;
  gap: 8px;
  padding: 0 10px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-default);
  color: var(--ink-secondary);
  cursor: pointer;
  font-size: var(--font-size-support);
  font-weight: 500;
  transition: all var(--xiaoai-motion);
}

.sidebar-collapse:hover {
  border-color: var(--stroke-default);
  background: var(--surface-subtle);
  color: var(--ink-primary);
}

.sidebar-collapse:focus-visible,
.sidebar-link:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: 2px;
}

.app-sidebar.is-drawer {
  width: 100%;
  height: 100%;
  border: 0;
}
</style>
