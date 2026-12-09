<script lang="ts" setup>
import { computed } from "vue";
import { useMediaQuery } from "@vueuse/core";
import {
  Database,
  Layers,
  LayoutDashboard,
  MessageSquareText,
  Menu,
  PanelLeftClose,
  PanelLeftOpen,
  PlugZap,
  Settings,
} from "@lucide/vue";
import { useI18n } from "vue-i18n";
import { useRoute } from "vue-router";
import { Separator } from "~/components/ui/separator";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from "~/components/ui/dropdown-menu";
import { Button } from "~/components/ui/button";
import { settingsNavigation, workspaceCurrent, workspaceNavigation } from "./workspaceNavigation";

const props = withDefaults(
  defineProps<{ drawer?: boolean; rail?: boolean; canCollapse?: boolean; collapsed?: boolean }>(),
  { drawer: false, rail: false, canCollapse: false, collapsed: false },
);
const emit = defineEmits<{ navigate: []; toggle: [] }>();
const { t } = useI18n();
const route = useRoute();
const short = useMediaQuery("(height < 26rem)");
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
  <aside class="app-sidebar" :class="{ 'is-rail': rail, 'is-drawer': drawer }">
    <nav class="sidebar-navigation" :aria-label="t('layout.side.workspace')">
      <DropdownMenu v-if="short">
        <DropdownMenuTrigger as-child>
          <Button
            type="button"
            variant="ghost"
            :size="rail ? 'icon' : 'default'"
            class="sidebar-short-trigger"
            :aria-label="t('layout.side.openNavigation')"
          >
            <Menu :size="17" :stroke-width="1.75" aria-hidden="true" />
            <span v-if="!rail">{{ t("layout.side.workspace") }}</span>
          </Button>
        </DropdownMenuTrigger>
        <DropdownMenuContent align="start" side="right" :collision-padding="8" class="min-w-40">
          <template v-for="(group, index) in groups" :key="group.key">
            <DropdownMenuSeparator v-if="index" />
            <DropdownMenuItem v-for="item in group.items" :key="item.path" as-child>
              <RouterLink
                :to="item.to"
                :aria-current="current(item.path)"
                @click="emit('navigate')"
              >
                <component :is="icons[item.key]" :size="16" aria-hidden="true" />
                {{ item.label }}
              </RouterLink>
            </DropdownMenuItem>
          </template>
          <DropdownMenuSeparator />
          <DropdownMenuItem as-child>
            <RouterLink
              :to="settingsNavigation.path"
              :aria-current="current(settingsNavigation.path)"
              @click="emit('navigate')"
            >
              <Settings :size="16" aria-hidden="true" />
              {{ t("layout.side.settings") }}
            </RouterLink>
          </DropdownMenuItem>
        </DropdownMenuContent>
      </DropdownMenu>
      <div v-else class="sidebar-groups">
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
      </div>

      <div v-if="!short" class="sidebar-footer">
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
          <span v-if="!rail" class="sidebar-label">{{ t("layout.side.settings") }}</span>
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
  </aside>
</template>

<style scoped>
.app-sidebar {
  display: flex;
  width: var(--console-sidebar-size);
  flex: 0 0 auto;
  min-height: 0;
  flex-direction: column;
  border-inline-end: 1px solid var(--stroke-default);
  background: var(--surface-default);
  color: var(--ink-secondary);
  transition: width var(--xiaoai-motion);
}
.sidebar-navigation {
  display: flex;
  min-height: 0;
  height: 100%;
  flex-direction: column;
  gap: 8px;
  padding: 12px 10px;
}
.sidebar-groups {
  display: flex;
  min-height: 0;
  flex-direction: column;
  gap: 16px;
  padding: 2px;
}
.sidebar-short-trigger {
  align-self: start;
}
.sidebar-group {
  flex: 0 0 auto;
  min-width: 0;
}
.sidebar-caption {
  padding: 4px 10px 6px;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  font-weight: 600;
}
.sidebar-links {
  display: grid;
  gap: 2px;
}
.sidebar-link {
  position: relative;
  display: flex;
  min-width: 0;
  min-height: 40px;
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
  background: var(--surface-subtle);
  color: var(--ink-primary);
}
.sidebar-link[data-current] {
  background: var(--brand-soft);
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
  gap: 6px;
  margin-block-start: auto;
}
.sidebar-toggle {
  justify-self: stretch;
  justify-content: flex-start;
  padding-inline: 10px;
}
.is-rail .sidebar-navigation {
  padding-inline: 6px;
}
.is-rail .sidebar-groups {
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
.is-rail .sidebar-toggle {
  justify-self: center;
}
.app-sidebar.is-drawer {
  width: 100%;
  height: auto;
  flex: 1 1 0;
  border: 0;
}
.is-drawer .sidebar-navigation {
  padding: 4px 12px 12px;
}
.is-drawer .sidebar-link {
  min-height: 44px;
}
@media (height < 33rem) {
  .sidebar-navigation {
    gap: 4px;
    padding-block: 6px;
  }
  .sidebar-groups,
  .is-rail .sidebar-groups {
    gap: 6px;
  }
  .sidebar-caption {
    padding-block: 2px;
  }
  .sidebar-link,
  .is-drawer .sidebar-link {
    min-height: 36px;
  }
}
</style>
