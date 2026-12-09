<script setup lang="ts">
import { Check, ChevronDown } from "@lucide/vue";
import { useMediaQuery } from "@vueuse/core";
import { computed, useTemplateRef, watch } from "vue";
import type { RouteLocationRaw } from "vue-router";
import { Button } from "~/components/ui/button";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuGroup,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from "~/components/ui/dropdown-menu";

export interface SectionNavItem {
  key: string;
  label: string;
  to: RouteLocationRaw;
  badge?: number | string;
}

export interface SectionNavGroup {
  key: string;
  /** Groups without a label are a plain run of links. */
  label?: string;
  items: SectionNavItem[];
}

const props = defineProps<{
  groups: SectionNavGroup[];
  /** Key of the current section. */
  active: string;
  label: string;
}>();

const compact = useMediaQuery("(width < 768px)");
const activeItem = computed(() =>
  props.groups.flatMap((group) => group.items).find((item) => item.key === props.active),
);
const navigation = useTemplateRef<HTMLElement>("navigation");
watch(
  [navigation, () => activeItem.value?.key, compact],
  ([container, key, isCompact]) => {
    if (!container || !key || isCompact || container.scrollHeight <= container.clientHeight) return;
    const current = container.querySelector('[aria-current="page"]')?.getBoundingClientRect();
    if (!current) return;
    const viewport = container.getBoundingClientRect();
    if (current.top < viewport.top) container.scrollTop -= viewport.top - current.top;
    else if (current.bottom > viewport.bottom)
      container.scrollTop += current.bottom - viewport.bottom;
  },
  { flush: "post" },
);
</script>

<template>
  <nav ref="navigation" class="section-nav" :aria-label="label">
    <DropdownMenu v-if="compact">
      <DropdownMenuTrigger as-child>
        <Button class="section-nav-trigger" type="button" variant="outline">
          <span>{{ label }}</span>
          <strong v-if="activeItem" class="section-nav-current">{{ activeItem.label }}</strong>
          <ChevronDown :size="16" :stroke-width="1.75" aria-hidden="true" />
        </Button>
      </DropdownMenuTrigger>
      <DropdownMenuContent
        align="start"
        :collision-padding="12"
        class="w-(--reka-dropdown-menu-trigger-width) max-h-(--reka-dropdown-menu-content-available-height) overflow-y-auto overscroll-contain"
      >
        <template v-for="(group, index) in groups" :key="group.key">
          <DropdownMenuSeparator v-if="index" />
          <DropdownMenuGroup :aria-label="group.label">
            <DropdownMenuLabel v-if="group.label" class="section-nav-menu-caption">
              {{ group.label }}
            </DropdownMenuLabel>
            <DropdownMenuItem v-for="item in group.items" :key="item.key" as-child>
              <RouterLink
                :to="item.to"
                class="section-nav-menu-link"
                :aria-current="item.key === active ? 'page' : undefined"
              >
                <Check
                  :class="{ invisible: item.key !== active }"
                  :size="16"
                  :stroke-width="1.75"
                  aria-hidden="true"
                />
                <span class="section-nav-menu-label">{{ item.label }}</span>
                <span v-if="item.badge !== undefined" class="section-nav-badge">{{
                  item.badge
                }}</span>
              </RouterLink>
            </DropdownMenuItem>
          </DropdownMenuGroup>
        </template>
      </DropdownMenuContent>
    </DropdownMenu>
    <template v-else>
      <div
        v-for="group in groups"
        :key="group.key"
        class="section-nav-group"
        :role="group.label ? 'group' : undefined"
        :aria-label="group.label"
      >
        <p v-if="group.label" class="section-nav-caption" aria-hidden="true">{{ group.label }}</p>
        <RouterLink
          v-for="item in group.items"
          :key="item.key"
          :to="item.to"
          class="section-nav-link"
          :class="{ 'is-active': item.key === active }"
          :aria-current="item.key === active ? 'page' : undefined"
        >
          <span class="section-nav-label">{{ item.label }}</span>
          <span v-if="item.badge !== undefined" class="section-nav-badge">{{ item.badge }}</span>
        </RouterLink>
      </div>
    </template>
  </nav>
</template>

<style scoped>
.section-nav {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 16px;
}

.section-nav-group {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.section-nav-caption {
  margin: 0;
  padding: 0 10px 4px;
  color: var(--ink-muted);
  font-size: var(--font-size-support);
  font-weight: 600;
  white-space: nowrap;
}

.section-nav-link {
  display: flex;
  min-height: var(--table-row-min);
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 0 10px;
  border-radius: var(--radius-control);
  color: var(--ink-secondary);
  font-size: var(--font-size-body);
  font-weight: 500;
  text-decoration: none;
  transition:
    color var(--xiaoai-motion),
    background-color var(--xiaoai-motion);
}

.section-nav-link:hover {
  background: var(--surface-subtle);
  color: var(--ink-primary);
}

.section-nav-link.is-active {
  background: var(--surface-subtle);
  color: var(--ink-primary);
  font-weight: 600;
}

.section-nav-link:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: -2px;
}

.section-nav-label {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.section-nav-badge {
  flex: 0 0 auto;
  color: var(--ink-muted);
  font-size: var(--font-size-support);
  font-variant-numeric: tabular-nums;
}

.section-nav-trigger {
  width: 100%;
  min-height: var(--list-row-height);
  justify-content: flex-start;
  gap: 12px;
  color: var(--ink-secondary);
}

.section-nav-current {
  overflow: hidden;
  margin-inline-start: auto;
  color: var(--ink-primary);
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.section-nav-menu-caption {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  font-weight: 600;
}

.section-nav-menu-link {
  min-height: var(--list-row-height);
  cursor: pointer;
  color: var(--ink-primary);
  text-decoration: none;
}

.section-nav-menu-link[aria-current="page"] {
  font-weight: 600;
}

.section-nav-menu-label {
  min-width: 0;
  flex: 1;
  overflow-wrap: anywhere;
}
</style>
