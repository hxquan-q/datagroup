<script setup lang="ts">
import { ChevronRight } from "@lucide/vue";
import { useMediaQuery } from "@vueuse/core";
import { computed, nextTick, onBeforeUnmount, ref, watch } from "vue";
import type { RouteLocationRaw } from "vue-router";
import { useRoute } from "vue-router";
import { useI18n } from "vue-i18n";
import { Button } from "~/components/ui/button";
import { useOverlayZIndex } from "~/lib/overlay";
import {
  Sheet,
  SheetContent,
  SheetDescription,
  SheetHeader,
  SheetTitle,
  SheetTrigger,
} from "~/components/ui/sheet";
import SectionNavList from "./SectionNavList.vue";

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

const props = withDefaults(
  defineProps<{
    groups: SectionNavGroup[];
    active: string;
    label: string;
    /** Desktop navigation shows group links beside the active group's page links on one row. */
    grouped?: boolean;
  }>(),
  { grouped: false },
);

const phone = useMediaQuery("(width < 768px)");
const open = ref(false);
const route = useRoute();
const { t } = useI18n();
const items = computed(() => props.groups.flatMap((group) => group.items));
const activeItem = computed(() => items.value.find((item) => item.key === props.active));
const activeGroup = computed(() =>
  props.groups.find((group) => group.items.some((item) => item.key === props.active)),
);
const groupTabs = computed(() =>
  props.groups.map((group) => {
    const current = group.items.some((item) => item.key === props.active);
    if (group.items.length === 1) {
      const [item] = group.items;
      return {
        key: group.key,
        label: item.label,
        to: item.to,
        badge: item.badge,
        ariaCurrent: current ? ("page" as const) : undefined,
      };
    }
    return {
      key: group.key,
      label: group.label ?? group.items[0].label,
      // The active group points to the current page so selecting it never discards page context.
      to: current ? (activeItem.value?.to ?? group.items[0].to) : group.items[0].to,
      badge: undefined,
      ariaCurrent: current ? ("true" as const) : undefined,
    };
  }),
);
const tabs = ref<HTMLElement>();
watch([phone, () => route.path], () => {
  open.value = false;
  closeFlyout();
});

/** Scroll a link into view inside its sub-tab list and the nav strip itself. */
function revealLink(link: HTMLElement) {
  const wrap = tabs.value;
  if (!wrap) return;
  for (const scroller of [link.closest<HTMLElement>(".section-sub-tabs"), wrap]) {
    if (!scroller || scroller.scrollWidth <= scroller.clientWidth + 1) continue;
    const visible = scroller.getBoundingClientRect();
    const box = link.getBoundingClientRect();
    if (box.left < visible.left + 4) scroller.scrollLeft -= visible.left - box.left + 12;
    else if (box.right > visible.right - 4) scroller.scrollLeft += box.right - visible.right + 12;
  }
}

// Reveal the active page link when a deep link or Back lands on a section scrolled out of view.
watch(
  [() => props.active, items, tabs],
  async () => {
    await nextTick();
    const wrap = tabs.value;
    const selected =
      wrap?.querySelector<HTMLElement>('.section-sub-tabs [aria-current="page"]') ??
      wrap?.querySelector<HTMLElement>('[aria-current="page"]');
    if (selected) revealLink(selected);
  },
  { immediate: true, flush: "post" },
);

function onTabsFocusIn(event: FocusEvent) {
  const target = event.target as HTMLElement | null;
  const link = target?.closest?.("a");
  // Moving a link under a pressed pointer would make the release miss it.
  if (link?.matches(":focus-visible")) revealLink(link);
}

/** Hover/focus preview of a group's pages; the group link itself still navigates on click or Enter. */
const flyoutKey = ref<string | null>(null);
const flyoutZIndex = useOverlayZIndex(computed(() => flyoutKey.value !== null));
const flyoutStyle = ref<Record<string, string>>({});
const flyoutEl = ref<HTMLElement>();
let flyoutAnchor: HTMLElement | null = null;
let restoringFocus = false;
let closeTimer: ReturnType<typeof setTimeout> | undefined;

const flyoutGroup = computed(() =>
  props.groups.find((group) => group.key === flyoutKey.value && group.items.length > 1),
);

function clearFlyoutTimer() {
  if (closeTimer !== undefined) clearTimeout(closeTimer);
  closeTimer = undefined;
}

function closeFlyout() {
  clearFlyoutTimer();
  flyoutKey.value = null;
  flyoutAnchor = null;
}

function scheduleFlyoutClose() {
  clearFlyoutTimer();
  closeTimer = setTimeout(() => {
    closeTimer = undefined;
    flyoutKey.value = null;
    flyoutAnchor = null;
  }, 140);
}

function openFlyout(key: string, anchor: HTMLElement) {
  const group = props.groups.find((item) => item.key === key);
  if (phone.value || !group || group.items.length <= 1) return;
  clearFlyoutTimer();
  const rect = anchor.getBoundingClientRect();
  flyoutStyle.value = {
    top: `${Math.round(rect.bottom + 4)}px`,
    left: `${Math.round(rect.left)}px`,
  };
  flyoutAnchor = anchor;
  flyoutKey.value = key;
}

function onGroupMouseEnter(key: string, event: MouseEvent) {
  const anchor = (event.currentTarget as HTMLElement | null)?.querySelector("a");
  if (anchor) openFlyout(key, anchor);
}

function onGroupFocusIn(key: string, event: FocusEvent) {
  if (restoringFocus) return;
  openFlyout(key, event.currentTarget as HTMLElement);
}

function onGroupFocusOut(event: FocusEvent) {
  const next = event.relatedTarget as Node | null;
  const current = event.currentTarget as HTMLElement | null;
  if (next && (flyoutEl.value?.contains(next) || current?.contains(next))) return;
  scheduleFlyoutClose();
}

async function onGroupKeydown(key: string, event: KeyboardEvent) {
  if (event.key !== "ArrowDown") return;
  const group = props.groups.find((item) => item.key === key);
  const anchor = event.currentTarget as HTMLElement | null;
  if (!group || group.items.length <= 1 || !anchor) return;
  event.preventDefault();
  openFlyout(key, anchor);
  await nextTick();
  flyoutEl.value?.querySelector<HTMLElement>("a")?.focus();
}

function onFlyoutFocusOut(event: FocusEvent) {
  const next = event.relatedTarget as Node | null;
  if (next && flyoutEl.value?.contains(next)) return;
  scheduleFlyoutClose();
}

function onFlyoutKeydown(event: KeyboardEvent) {
  if (event.key === "Escape") {
    event.preventDefault();
    event.stopPropagation();
    const anchor = flyoutAnchor;
    closeFlyout();
    restoringFocus = true;
    anchor?.focus();
    restoringFocus = false;
    return;
  }
  if (event.key !== "ArrowDown" && event.key !== "ArrowUp") return;
  const links = Array.from(flyoutEl.value?.querySelectorAll<HTMLElement>("a") ?? []);
  const index = links.indexOf(document.activeElement as HTMLElement);
  if (!links.length || index < 0) return;
  event.preventDefault();
  const next =
    event.key === "ArrowDown"
      ? (index + 1) % links.length
      : (index - 1 + links.length) % links.length;
  links[next].focus();
}

watch(flyoutKey, (key) => {
  if (key) window.addEventListener("scroll", closeFlyout, true);
  else window.removeEventListener("scroll", closeFlyout, true);
});
onBeforeUnmount(() => {
  clearFlyoutTimer();
  window.removeEventListener("scroll", closeFlyout, true);
});
</script>

<template>
  <nav
    v-if="!phone"
    ref="tabs"
    class="section-nav section-tabs"
    :class="{ 'section-tabs-grouped': grouped }"
    :aria-label="label"
    data-section-navigation-tabs
    @focusin="onTabsFocusIn"
  >
    <template v-if="grouped">
      <ul class="section-tabs-list">
        <li
          v-for="tab in groupTabs"
          :key="tab.key"
          @mouseenter="onGroupMouseEnter(tab.key, $event)"
          @mouseleave="scheduleFlyoutClose"
        >
          <RouterLink
            :to="tab.to"
            class="section-tab"
            :aria-current="tab.ariaCurrent"
            @focusin="onGroupFocusIn(tab.key, $event)"
            @focusout="onGroupFocusOut"
            @keydown="onGroupKeydown(tab.key, $event)"
          >
            <span class="section-tab-label">{{ tab.label }}</span>
            <span v-if="tab.badge !== undefined" class="section-tab-badge">{{ tab.badge }}</span>
          </RouterLink>
        </li>
      </ul>
      <ul
        v-if="activeGroup && activeGroup.items.length > 1"
        class="section-sub-tabs"
        :aria-label="activeGroup.label"
      >
        <li v-for="item in activeGroup.items" :key="item.key">
          <RouterLink
            :to="item.to"
            class="section-sub-tab"
            :aria-current="item.key === active ? 'page' : undefined"
          >
            <span class="section-sub-tab-label">{{ item.label }}</span>
            <span v-if="item.badge !== undefined" class="section-tab-badge">{{ item.badge }}</span>
          </RouterLink>
        </li>
      </ul>
    </template>
    <ul v-else class="section-tabs-list">
      <li v-for="item in items" :key="item.key">
        <RouterLink
          :to="item.to"
          class="section-tab"
          :aria-current="item.key === active ? 'page' : undefined"
        >
          <span class="section-tab-label">{{ item.label }}</span>
          <span v-if="item.badge !== undefined" class="section-tab-badge">{{ item.badge }}</span>
        </RouterLink>
      </li>
    </ul>
  </nav>
  <nav v-else class="section-nav section-nav-mobile" :aria-label="label">
    <Sheet v-model:open="open">
      <SheetTrigger as-child>
        <Button type="button" variant="ghost" class="section-nav-trigger">
          <span class="section-nav-trigger-label">{{ label }}</span>
          <strong v-if="activeItem" class="section-nav-current">{{ activeItem.label }}</strong>
          <ChevronRight :size="16" :stroke-width="1.75" aria-hidden="true" />
        </Button>
      </SheetTrigger>
      <SheetContent
        side="left"
        class="w-full max-w-none gap-0 border-0 p-0 sm:max-w-none"
        data-section-navigation-sheet
      >
        <SheetHeader class="section-nav-sheet-heading">
          <SheetTitle>{{ label }}</SheetTitle>
          <SheetDescription class="sr-only">
            {{ t("common.sectionNavigationDescription") }}
          </SheetDescription>
        </SheetHeader>
        <SectionNavList :label="label" :groups="groups" :active="active" @navigate="open = false" />
      </SheetContent>
    </Sheet>
  </nav>
  <Teleport to="body">
    <div
      v-if="flyoutGroup"
      ref="flyoutEl"
      class="section-group-flyout"
      :style="[flyoutStyle, flyoutZIndex ? { zIndex: flyoutZIndex } : {}]"
      role="group"
      :aria-label="flyoutGroup.label"
      @mouseenter="clearFlyoutTimer"
      @mouseleave="scheduleFlyoutClose"
      @focusin="clearFlyoutTimer"
      @focusout="onFlyoutFocusOut"
      @keydown="onFlyoutKeydown"
    >
      <RouterLink
        v-for="item in flyoutGroup.items"
        :key="item.key"
        :to="item.to"
        class="section-flyout-link"
        :data-active="item.key === active ? 'true' : undefined"
        @click="closeFlyout"
      >
        <span class="truncate">{{ item.label }}</span>
        <span v-if="item.badge !== undefined" class="section-tab-badge">{{ item.badge }}</span>
      </RouterLink>
    </div>
  </Teleport>
</template>

<style scoped>
.section-tabs {
  min-inline-size: 0;
  overflow-x: auto;
  overflow-y: hidden;
  border-block-end: 1px solid var(--stroke-default);
  overscroll-behavior-x: contain;
  scrollbar-width: none;
}

.section-tabs::-webkit-scrollbar {
  display: none;
}

.section-tabs-grouped {
  display: flex;
  block-size: 40px;
  flex-wrap: nowrap;
  align-items: center;
  justify-content: flex-start;
  column-gap: 20px;
}

.section-tabs-grouped > .section-tabs-list {
  flex: none;
  gap: 20px;
}

.section-tabs-grouped > .section-tabs-list:has(+ .section-sub-tabs) {
  padding-inline-end: 20px;
  border-inline-end: 1px solid var(--stroke-default);
}

.section-tabs-list {
  display: flex;
  min-inline-size: max-content;
  align-items: stretch;
  gap: 24px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.section-tabs-list li {
  display: flex;
}

.section-tab {
  display: inline-flex;
  min-block-size: 40px;
  align-items: center;
  gap: 6px;
  margin-block-end: -1px;
  padding: 0 2px;
  border-block-end: 2px solid transparent;
  color: var(--ink-secondary);
  font-size: var(--font-size-body);
  font-weight: 400;
  text-decoration: none;
  white-space: nowrap;
  transition:
    color var(--xiaoai-motion),
    border-color var(--xiaoai-motion);
}

.section-tab:hover {
  color: var(--ink-heading);
}

.section-tab:focus-visible {
  border-radius: var(--radius-control);
  outline: 2px solid var(--focus-ring);
  outline-offset: -2px;
}

.section-tab[aria-current="page"],
.section-tab[aria-current="true"] {
  border-block-end-color: var(--brand-link);
  color: var(--brand-link);
  font-weight: 600;
}

.section-tab-badge {
  flex: none;
  min-width: 18px;
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  background: var(--surface-subtle);
  color: var(--ink-secondary);
  font-family: var(--font-sans);
  font-size: var(--font-size-support);
  font-weight: 500;
  font-variant-numeric: tabular-nums;
  line-height: 16px;
  text-align: center;
  transition:
    background-color var(--xiaoai-motion),
    color var(--xiaoai-motion);
}

.section-tabs-grouped > .section-tabs-list .section-tab {
  block-size: 40px;
  min-block-size: 40px;
  margin-block-end: -1px;
  padding: 0 2px;
  border-block-end: 2px solid transparent;
  border-radius: 0;
  font-weight: 500;
  transition: color var(--xiaoai-motion);
}

.section-tabs-grouped > .section-tabs-list .section-tab:hover {
  background: transparent;
  color: var(--ink-heading);
}

.section-tabs-grouped > .section-tabs-list .section-tab[aria-current="page"],
.section-tabs-grouped > .section-tabs-list .section-tab[aria-current="true"] {
  border-block-end-color: var(--brand-link);
  background: transparent;
  color: var(--brand-link);
  font-weight: 600;
}

.section-sub-tabs {
  display: flex;
  min-inline-size: 0;
  block-size: 40px;
  flex: 0 1 auto;
  align-items: stretch;
  gap: 20px;
  margin: 0;
  padding: 0;
  overflow-x: auto;
  overflow-y: hidden;
  border: 0;
  background: transparent;
  list-style: none;
  scrollbar-width: none;
}

.section-sub-tabs::-webkit-scrollbar {
  display: none;
}

.section-sub-tabs li {
  display: flex;
  flex: none;
}

.section-sub-tab {
  display: inline-flex;
  block-size: 40px;
  align-items: center;
  gap: 6px;
  margin-block-end: -1px;
  padding: 0 2px;
  border-block-end: 2px solid transparent;
  color: var(--ink-secondary);
  font-size: var(--font-size-body);
  font-weight: 400;
  text-decoration: none;
  white-space: nowrap;
  transition:
    color var(--xiaoai-motion),
    border-color var(--xiaoai-motion);
}

.section-sub-tab:hover {
  color: var(--ink-heading);
}

.section-sub-tab[aria-current="page"] {
  border-block-end-color: var(--brand-link);
  color: var(--brand-link);
  font-weight: 600;
}

.section-sub-tab:focus-visible {
  border-radius: 4px;
  outline: 2px solid var(--focus-ring);
  outline-offset: -2px;
}

@media (height < 40rem) {
  .section-tab {
    min-block-size: 32px;
  }

  .section-tabs-grouped,
  .section-sub-tabs,
  .section-sub-tab {
    block-size: 32px;
  }

  .section-tabs-grouped > .section-tabs-list .section-tab {
    block-size: 32px;
    min-block-size: 32px;
    padding: 0 2px;
  }
}

.section-nav-mobile {
  min-inline-size: 0;
  border-block-end: 1px solid var(--stroke-default);
  background: var(--surface-default);
}

.section-nav-trigger {
  width: 100%;
  min-height: var(--list-row-height);
  justify-content: flex-start;
  gap: 10px;
  padding-inline: 16px;
  border-radius: 0;
  color: var(--ink-secondary);
}

.section-nav-trigger-label {
  color: var(--ink-muted);
  font-size: var(--font-size-support);
  font-weight: 400;
  letter-spacing: 0.01em;
}

.section-nav-trigger :deep(svg) {
  flex: none;
  color: var(--ink-muted);
}

.section-nav-current {
  min-width: 0;
  overflow: hidden;
  margin-inline-start: auto;
  color: var(--ink-heading);
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.section-nav-sheet-heading {
  flex-shrink: 0;
  padding: 20px 56px 16px 16px;
  border-block-end: 1px solid var(--stroke-default);
}
.section-group-flyout {
  position: fixed;
  display: flex;
  min-width: 176px;
  max-width: 280px;
  flex-direction: column;
  gap: 2px;
  padding: 4px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-default);
  box-shadow: var(--shadow-overlay);
}

.section-flyout-link {
  display: flex;
  min-height: 32px;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 6px 10px;
  border-radius: calc(var(--radius-control) - 2px);
  color: var(--ink-primary);
  font-size: var(--font-size-body);
  font-weight: 400;
  line-height: 20px;
  text-decoration: none;
}

.section-flyout-link:hover {
  background: var(--surface-subtle);
  text-decoration: none;
}

.section-flyout-link:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: -2px;
}

.section-flyout-link[data-active="true"] {
  color: var(--brand-link);
  font-weight: 600;
}
</style>
