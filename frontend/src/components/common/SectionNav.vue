<script setup lang="ts">
import { ChevronDown } from "@lucide/vue";
import { useElementSize, useMediaQuery } from "@vueuse/core";
import { computed, nextTick, useTemplateRef, watch } from "vue";
import type { RouteLocationRaw } from "vue-router";
import { Button } from "~/components/ui/button";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuGroup,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuSub,
  DropdownMenuSubContent,
  DropdownMenuSubTrigger,
  DropdownMenuTrigger,
} from "~/components/ui/dropdown-menu";
import SectionNavMenuLink from "./SectionNavMenuLink.vue";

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

const phone = useMediaQuery("(width < 768px)");
const shortMenu = useMediaQuery("(height < 48rem)");
const navigation = useTemplateRef<HTMLElement>("navigation");
const fullNavigation = useTemplateRef<HTMLElement>("fullNavigation");
const { height: availableHeight } = useElementSize(navigation);
const { height: requiredHeight } = useElementSize(fullNavigation);
const compact = computed(
  () =>
    phone.value || (availableHeight.value > 0 && requiredHeight.value > availableHeight.value + 1),
);
const activeItem = computed(() =>
  props.groups.flatMap((group) => group.items).find((item) => item.key === props.active),
);
watch(compact, async (folded) => {
  const nav = navigation.value;
  const focus = document.activeElement;
  if (!nav || !focus || !nav.contains(focus)) return;
  const switchingView = folded
    ? fullNavigation.value?.contains(focus)
    : focus.matches("[data-section-menu-trigger]");
  if (!switchingView) return;
  await nextTick();
  const selector = folded ? "[data-section-menu-trigger]" : '[aria-current="page"]';
  nav.querySelector<HTMLElement>(selector)?.focus({ preventScroll: true });
});
</script>

<template>
  <nav
    ref="navigation"
    class="section-nav"
    :class="{ 'section-nav--compact': compact }"
    :aria-label="label"
  >
    <DropdownMenu v-if="compact">
      <DropdownMenuTrigger as-child>
        <Button
          class="section-nav-trigger"
          type="button"
          variant="outline"
          data-section-menu-trigger
        >
          <span class="section-nav-trigger-label">{{ label }}</span>
          <strong v-if="activeItem" class="section-nav-current">{{ activeItem.label }}</strong>
          <ChevronDown :size="16" :stroke-width="1.75" aria-hidden="true" />
        </Button>
      </DropdownMenuTrigger>
      <DropdownMenuContent
        align="start"
        :collision-padding="12"
        :class="shortMenu ? 'min-w-40 w-max max-w-48' : 'w-(--reka-dropdown-menu-trigger-width)'"
      >
        <template v-for="(group, index) in groups" :key="group.key">
          <DropdownMenuSeparator v-if="index && !shortMenu" />
          <!-- Short windows show small menus for one group instead of a scrolling list. -->
          <DropdownMenuSub v-if="shortMenu && group.label && group.items.length > 1">
            <DropdownMenuSubTrigger class="section-nav-short-group">
              {{ group.label }}
            </DropdownMenuSubTrigger>
            <DropdownMenuSubContent :collision-padding="8" class="min-w-28 max-w-44">
              <SectionNavMenuLink
                v-for="item in group.items"
                :key="item.key"
                :item="item"
                :active="item.key === active"
                compact
              />
            </DropdownMenuSubContent>
          </DropdownMenuSub>
          <DropdownMenuGroup v-else :aria-label="group.label">
            <DropdownMenuLabel v-if="group.label && !shortMenu" class="section-nav-menu-caption">
              {{ group.label }}
            </DropdownMenuLabel>
            <SectionNavMenuLink
              v-for="item in group.items"
              :key="item.key"
              :item="item"
              :active="item.key === active"
              :compact="shortMenu"
            />
          </DropdownMenuGroup>
        </template>
      </DropdownMenuContent>
    </DropdownMenu>
    <div
      ref="fullNavigation"
      class="section-nav-full"
      :class="{ 'section-nav-full--measure': compact }"
      :inert="compact || undefined"
      :aria-hidden="compact || undefined"
    >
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
    </div>
  </nav>
</template>

<style scoped>
.section-nav {
  position: relative;
  min-inline-size: 0;
  min-block-size: 0;
  overflow: clip;
}

.section-nav-full {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

/* The same natural content supplies the fit measurement, but it cannot be focused when folded. */
.section-nav-full--measure {
  position: absolute;
  inset-block-start: 0;
  inset-inline: 0;
  visibility: hidden;
  pointer-events: none;
}

.section-nav-short-group {
  min-block-size: 32px;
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

@media (width >= 768px) {
  .section-nav--compact .section-nav-trigger {
    display: grid;
    height: auto;
    grid-template-columns: minmax(0, 1fr) auto;
    gap: 2px 8px;
    padding-block: 8px;
    text-align: start;
  }

  .section-nav-trigger-label {
    grid-column: 1;
  }

  .section-nav--compact .section-nav-current {
    grid-column: 1;
    grid-row: 2;
    margin: 0;
  }

  .section-nav--compact .section-nav-trigger > svg {
    grid-column: 2;
    grid-row: 1 / span 2;
  }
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
</style>
