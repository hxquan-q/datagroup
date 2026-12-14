<script lang="ts" setup>
import { computed } from "vue";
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
import { useRoute } from "vue-router";
import { Button } from "~/components/ui/button";
import { Separator } from "~/components/ui/separator";
import { settingsNavigation, workspaceCurrent, workspaceNavigation } from "./workspaceNavigation";

const props = withDefaults(
  defineProps<{ drawer?: boolean; rail?: boolean; canCollapse?: boolean; collapsed?: boolean }>(),
  { drawer: false, rail: false, canCollapse: false, collapsed: false },
);
const emit = defineEmits<{ navigate: []; toggle: [] }>();
const { t } = useI18n();
const route = useRoute();
const icons = {
  askData: MessageSquareText,
  overview: LayoutDashboard,
  dataSources: Database,
  subjects: Layers,
  mcpServices: PlugZap,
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
    })),
  })),
);
const current = (path: string) => workspaceCurrent(route.path, path);
const collapseText = computed(() =>
  t(props.collapsed ? "layout.side.expand" : "layout.side.collapse"),
);
</script>

<template>
  <el-aside
    class="app-sidebar"
    :class="{ 'is-rail': rail, 'is-drawer': drawer }"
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
          <p v-if="!rail" class="sidebar-caption" aria-hidden="true">{{ group.label }}</p>
          <ul class="sidebar-links">
            <li v-for="item in group.items" :key="item.path">
              <RouterLink
                :to="item.to"
                class="sidebar-link"
                :data-current="current(item.path)"
                :aria-current="current(item.path)"
                :title="rail ? item.label : undefined"
                :aria-label="item.label"
                @click="emit('navigate')"
              >
                <component
                  :is="icons[item.key]"
                  :size="17"
                  :stroke-width="1.75"
                  aria-hidden="true"
                />
                <span v-if="!rail" class="sidebar-label">{{ item.label }}</span>
              </RouterLink>
            </li>
          </ul>
        </div>
      </el-scrollbar>

      <div v-if="!drawer" id="workspace-history" />

      <div class="sidebar-footer">
        <Separator />
        <RouterLink
          :to="settingsNavigation.path"
          class="sidebar-link"
          :data-current="current(settingsNavigation.path)"
          :aria-current="current(settingsNavigation.path)"
          :title="rail ? t('layout.side.settings') : undefined"
          :aria-label="t('layout.side.settings')"
          @click="emit('navigate')"
        >
          <Settings :size="17" :stroke-width="1.75" aria-hidden="true" />
          <span class="sidebar-label">{{ t("layout.side.settings") }}</span>
        </RouterLink>
        <Button
          v-if="canCollapse"
          type="button"
          variant="ghost"
          :size="rail ? 'icon' : 'default'"
          class="sidebar-toggle"
          :aria-label="collapseText"
          :title="collapseText"
          :aria-expanded="!rail"
          @click="emit('toggle')"
        >
          <PanelLeftOpen v-if="rail" :size="16" :stroke-width="1.75" aria-hidden="true" />
          <PanelLeftClose v-else :size="16" :stroke-width="1.75" aria-hidden="true" />
          <span v-if="!rail">{{ collapseText }}</span>
        </Button>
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
  transition: width var(--xiaoai-motion);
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
  font-weight: 400;
  letter-spacing: 0.01em;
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
.sidebar-link[data-current] {
  background: var(--brand-soft);
  outline: 1px solid var(--selection-border);
  outline-offset: -1px;
  color: var(--ink-heading);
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
.sidebar-toggle {
  width: 100%;
  height: 32px;
  min-height: 32px;
  justify-content: flex-start;
  gap: 10px;
  padding-inline: 10px;
  color: var(--ink-muted);
  font-size: var(--font-size-support);
  font-weight: 400;
}
.sidebar-toggle:hover {
  color: var(--ink-primary);
}
.is-rail .sidebar-navigation {
  padding-inline: 6px;
}
.is-rail .sidebar-scroll :deep(.sidebar-groups) {
  gap: 10px;
}
.is-rail .sidebar-group + .sidebar-group {
  padding-block-start: 6px;
  border-block-start: 1px solid var(--stroke-default);
}
.is-rail .sidebar-link {
  justify-content: center;
  padding-inline: 0;
}
.is-rail:not(:has([data-docked-history])) .sidebar-footer .sidebar-label {
  display: none;
}
.is-rail .sidebar-toggle {
  width: 30px;
  height: 30px;
  min-height: 30px;
  justify-self: center;
  padding: 0;
}

/* Workspace shortcuts sit above the docked history. */
.app-sidebar:has([data-docked-history]) {
  .sidebar-navigation {
    padding-inline: 12px;
  }
  .sidebar-scroll {
    flex: none;
    height: auto;
  }
  .sidebar-scroll :deep(.sidebar-groups) {
    flex-direction: row;
    justify-content: space-between;
    gap: 4px;
  }
  .sidebar-group + .sidebar-group {
    padding-block-start: 0;
    border-block-start: 0;
  }
  .sidebar-links {
    display: flex;
    gap: 4px;
  }
  .sidebar-link {
    width: 40px;
  }
  .sidebar-footer .sidebar-link {
    width: 100%;
    justify-content: flex-start;
    padding-inline: 10px;
  }
}

#workspace-history:empty {
  display: none;
}

#workspace-history:has([data-docked-history]) {
  display: flex;
  flex: 1 1 0;
  flex-direction: column;
  min-height: 0;
  border-block-start: 1px solid var(--stroke-default);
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
