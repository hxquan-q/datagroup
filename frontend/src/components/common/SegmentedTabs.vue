<script setup lang="ts">
import { RovingFocusGroup, RovingFocusItem, TabsList, TabsTrigger } from "reka-ui";
import { useMediaQuery, useResizeObserver } from "@vueuse/core";
import { onMounted, ref, watch } from "vue";
import { getTabScrollLayout } from "~/utils/segmented-tab-scroll";

export interface SegmentedTabItem {
  key: string;
  label: string;
  badge?: number | string;
}

defineOptions({ inheritAttrs: false });

/** A section switch for toolbars and in-panel views; page sections use SectionNav. */
const props = defineProps<{ tabs: readonly SegmentedTabItem[]; embedded?: boolean }>();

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
</script>

<template>
  <TabsList v-if="embedded" as-child>
    <div ref="tablist" v-bind="$attrs" class="segmented-tabs">
      <TabsTrigger v-for="tab in tabs" :key="tab.key" :value="tab.key" class="segmented-tab">
        <span>{{ tab.label }}</span>
        <span v-if="tab.badge !== undefined" class="segmented-tab-badge">{{ tab.badge }}</span>
      </TabsTrigger>
    </div>
  </TabsList>
  <RovingFocusGroup
    v-else
    as-child
    orientation="horizontal"
    :loop="true"
    :current-tab-stop-id="activeKey"
  >
    <div ref="tablist" v-bind="$attrs" class="segmented-tabs" role="tablist">
      <RovingFocusItem
        v-for="tab in tabs"
        :key="tab.key"
        as-child
        :tab-stop-id="tab.key"
        :active="activeKey === tab.key"
      >
        <button
          type="button"
          role="tab"
          :aria-selected="activeKey === tab.key"
          class="segmented-tab"
          @focus="activeKey = tab.key"
          @click="activeKey = tab.key"
        >
          <span>{{ tab.label }}</span>
          <span v-if="tab.badge !== undefined" class="segmented-tab-badge">{{ tab.badge }}</span>
        </button>
      </RovingFocusItem>
    </div>
  </RovingFocusGroup>
</template>

<style scoped>
.segmented-tabs {
  display: flex;
  width: 100%;
  max-width: 100%;
  min-width: 0;
  flex-wrap: nowrap;
  gap: 2px;
  padding: 0 3px;
  overflow-x: auto;
  border-block-end: 1px solid var(--stroke-default);
  scrollbar-width: none;
}

.segmented-tabs::-webkit-scrollbar {
  display: none;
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
  min-height: 30px;
  padding: 0 14px;
  border-block-end: 2px solid transparent;
  transition:
    color var(--xiaoai-motion),
    background-color var(--xiaoai-motion),
    box-shadow var(--xiaoai-motion);
}

.segmented-tab:hover {
  color: var(--ink-primary);
}

.segmented-tab[aria-selected="true"] {
  border-block-end-color: var(--brand-link);
  color: var(--brand-link);
  font-weight: 600;
}

.segmented-tab:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: -2px;
}

.segmented-tab-badge {
  min-width: 18px;
  padding: 1px 6px;
  border-radius: var(--radius-pill);
  background: var(--surface-subtle);
  color: var(--ink-secondary);
  font-family: var(--font-mono);
  font-size: var(--font-size-support);
  font-weight: 500;
  line-height: 16px;
  text-align: center;
}

.segmented-tab[aria-selected="true"] .segmented-tab-badge {
  background: var(--brand-soft);
  color: var(--brand-link);
}

@media (width < 768px) {
  .segmented-tabs {
    gap: 4px;
    padding-inline-end: calc(3px + var(--tabs-end-space, 0px));
    scroll-padding-inline: 3px;
    scroll-snap-type: x mandatory;
  }

  .segmented-tab {
    min-height: 44px;
    padding-inline: 12px;
    scroll-snap-align: start;
  }
}
</style>
