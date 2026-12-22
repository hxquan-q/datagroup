<script setup lang="ts">
import { ChevronRight } from "@lucide/vue";
import { useMediaQuery } from "@vueuse/core";
import { computed, nextTick, ref, watch } from "vue";
import type { RouteLocationRaw } from "vue-router";
import { useRoute } from "vue-router";
import { useI18n } from "vue-i18n";
import { Button } from "~/components/ui/button";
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

const props = defineProps<{
  groups: SectionNavGroup[];
  active: string;
  label: string;
}>();

const phone = useMediaQuery("(width < 768px)");
const open = ref(false);
const route = useRoute();
const { t } = useI18n();
const items = computed(() => props.groups.flatMap((group) => group.items));
const activeItem = computed(() => items.value.find((item) => item.key === props.active));
const tabs = ref<HTMLElement>();
watch([phone, () => route.path], () => (open.value = false));

// Reveal the active tab when a deep link or Back lands on a section scrolled out of view.
watch(
  [() => props.active, items, tabs],
  async () => {
    await nextTick();
    const wrap = tabs.value;
    const selected = wrap?.querySelector<HTMLElement>('[aria-current="page"]');
    if (!wrap || !selected) return;
    const visible = wrap.getBoundingClientRect();
    const box = selected.getBoundingClientRect();
    if (box.left < visible.left) wrap.scrollLeft -= visible.left - box.left + 16;
    else if (box.right > visible.right) wrap.scrollLeft += box.right - visible.right + 16;
  },
  { immediate: true, flush: "post" },
);
</script>

<template>
  <nav
    v-if="!phone"
    ref="tabs"
    class="section-nav section-tabs"
    :aria-label="label"
    data-section-navigation-tabs
  >
    <ul class="section-tabs-list">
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

.section-tab[aria-current="page"] {
  border-block-end-color: var(--brand-link);
  color: var(--brand-link);
  font-weight: 600;
}

.section-tab:focus-visible {
  border-radius: var(--radius-control);
  outline: 2px solid var(--focus-ring);
  outline-offset: -2px;
}

.section-tab-badge {
  min-width: 18px;
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  background: var(--surface-subtle);
  color: var(--ink-secondary);
  font-family: var(--font-mono);
  font-size: var(--font-size-support);
  font-weight: 500;
  font-variant-numeric: tabular-nums;
  line-height: 16px;
  text-align: center;
  transition:
    background-color var(--xiaoai-motion),
    color var(--xiaoai-motion);
}

.section-tab[aria-current="page"] .section-tab-badge {
  background: var(--brand-soft);
  color: var(--brand-link);
}

@media (height < 40rem) {
  .section-tab {
    min-block-size: 32px;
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
</style>
