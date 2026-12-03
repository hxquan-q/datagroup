<script setup lang="ts">
import { useMediaQuery, useResizeObserver } from "@vueuse/core";
import { onMounted, ref, watch } from "vue";
import { getTabScrollLayout } from "~/utils/segmented-tab-scroll";

export interface SegmentedTabItem {
  key: string;
  label: string;
  badge?: number | string;
}

const props = withDefaults(
  defineProps<{
    tabs: SegmentedTabItem[];
    /** pill for toolbars and in-panel switches; page for the tab rail under a page title. */
    variant?: "pill" | "page";
  }>(),
  { variant: "pill" },
);

const activeKey = defineModel<string>({ required: true });
const tablist = ref<HTMLElement>();
const phone = useMediaQuery("(width < 768px)");

function revealActiveTab() {
  const list = tablist.value;
  const tab = list?.querySelector('[aria-selected="true"]');
  if (!list || !tab) return;
  const bounds = list.getBoundingClientRect();
  if (phone.value) {
    const tabs = Array.from(list.querySelectorAll('[role="tab"]'));
    const scroll = list.scrollLeft;
    const inset = parseFloat(getComputedStyle(list).paddingLeft);
    const { start, endSpace } = getTabScrollLayout(
      tabs.map((item) => {
        const { left, right } = item.getBoundingClientRect();
        return { left: left - bounds.left + scroll, right: right - bounds.left + scroll };
      }),
      tabs.indexOf(tab),
      list.clientWidth,
      inset,
      scroll,
    );
    list.style.setProperty("--tabs-end-space", `${endSpace}px`);
    list.scrollLeft = start;
    return;
  }

  const { left, right } = tab.getBoundingClientRect();
  if (left < bounds.left) list.scrollLeft -= bounds.left - left + 4;
  if (right > bounds.right) list.scrollLeft += right - bounds.right + 4;
}

onMounted(revealActiveTab);
watch([activeKey, () => props.tabs, phone], revealActiveTab, { flush: "post" });
useResizeObserver(tablist, revealActiveTab);

function handleKeydown(event: KeyboardEvent, index: number) {
  let nextIndex: number | null = null;

  if (event.key === "ArrowRight") nextIndex = (index + 1) % props.tabs.length;
  if (event.key === "ArrowLeft") nextIndex = (index - 1 + props.tabs.length) % props.tabs.length;
  if (event.key === "Home") nextIndex = 0;
  if (event.key === "End") nextIndex = props.tabs.length - 1;
  if (nextIndex === null || !props.tabs[nextIndex]) return;

  event.preventDefault();
  activeKey.value = props.tabs[nextIndex].key;

  const tablist = (event.currentTarget as HTMLElement).closest('[role="tablist"]');
  tablist
    ?.querySelectorAll<HTMLButtonElement>('[role="tab"]')
    [nextIndex]?.focus({ preventScroll: true });
}
</script>

<template>
  <div ref="tablist" class="segmented-tabs" :class="`segmented-tabs--${variant}`" role="tablist">
    <button
      v-for="(tab, index) in tabs"
      :key="tab.key"
      type="button"
      role="tab"
      :aria-selected="activeKey === tab.key"
      :tabindex="activeKey === tab.key ? 0 : -1"
      class="segmented-tab"
      :class="{ 'is-active': activeKey === tab.key }"
      @click="activeKey = tab.key"
      @keydown="handleKeydown($event, index)"
    >
      <span>{{ tab.label }}</span>
      <span v-if="tab.badge !== undefined" class="segmented-tab-badge">{{ tab.badge }}</span>
    </button>
  </div>
</template>

<style scoped>
.segmented-tabs {
  display: flex;
  width: 100%;
  max-width: 100%;
  min-width: 0;
  flex-wrap: nowrap;
  overflow-x: auto;
  scrollbar-width: none;
}

.segmented-tabs::-webkit-scrollbar {
  display: none;
}

.segmented-tabs--pill {
  gap: 2px;
  padding: 3px;
  border-radius: var(--radius-pill);
  background: var(--surface-subtle);
}

.segmented-tabs--page {
  gap: 24px;
  padding: 0;
  border-bottom: 1px solid var(--stroke-default);
  border-radius: 0;
  background: transparent;
}

.segmented-tab {
  display: flex;
  flex: 0 0 auto;
  align-items: center;
  gap: 8px;
  border: 0;
  background: transparent;
  color: var(--ink-secondary);
  cursor: pointer;
  font-size: var(--font-size-body);
  font-weight: 500;
  white-space: nowrap;
}

.segmented-tabs--pill .segmented-tab {
  min-height: 30px;
  padding: 0 14px;
  border-radius: var(--radius-pill);
  transition:
    color var(--xiaoai-motion),
    background-color var(--xiaoai-motion),
    box-shadow var(--xiaoai-motion);
}

.segmented-tabs--page .segmented-tab {
  min-height: var(--list-row-height);
  padding: 0 1px;
  border-radius: 0;
  transition:
    color var(--xiaoai-motion),
    box-shadow var(--xiaoai-motion);
}

.segmented-tab:hover {
  color: var(--ink-primary);
}

.segmented-tabs--pill .segmented-tab.is-active {
  background: var(--surface-default);
  color: var(--ink-primary);
  box-shadow: var(--shadow-segment);
}

.segmented-tabs--page .segmented-tab.is-active {
  color: var(--ink-primary);
  box-shadow: inset 0 -2px 0 var(--brand-primary);
}

.segmented-tab:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: 2px;
}

.segmented-tab-badge {
  min-width: 18px;
  padding: 1px 6px;
  border-radius: var(--radius-pill);
  background: var(--surface-default);
  color: var(--ink-secondary);
  font-family: var(--font-mono);
  font-size: var(--font-size-support);
  font-weight: 500;
  line-height: 16px;
  text-align: center;
}

.segmented-tabs--page .segmented-tab-badge {
  min-width: 0;
  padding: 0;
  background: transparent;
  color: var(--ink-muted);
  font-family: inherit;
  font-size: var(--font-size-body);
  font-weight: 400;
}

.segmented-tabs--pill .segmented-tab.is-active .segmented-tab-badge {
  background: var(--brand-soft);
  color: var(--brand-link);
}

@media (width < 768px) {
  .segmented-tabs--pill {
    gap: 4px;
    padding-inline-end: calc(3px + var(--tabs-end-space, 0px));
    scroll-padding-inline: 3px;
    scroll-snap-type: x mandatory;
  }

  .segmented-tabs--page {
    gap: 20px;
    padding-inline-end: var(--tabs-end-space, 0px);
    scroll-padding-inline: 0;
    scroll-snap-type: x mandatory;
  }

  .segmented-tabs--pill .segmented-tab {
    min-height: 40px;
    padding-inline: 12px;
    scroll-snap-align: start;
  }

  .segmented-tabs--page .segmented-tab {
    min-height: 44px;
    scroll-snap-align: start;
  }
}
</style>
