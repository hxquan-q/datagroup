<script setup lang="ts">
import { nextTick, useTemplateRef, watch } from "vue";
import type { ScrollbarInstance } from "element-plus";
import type { SectionNavItem } from "./SectionNav.vue";

const props = defineProps<{
  items: SectionNavItem[];
  active: string;
  label: string;
}>();
const emit = defineEmits<{ navigate: [] }>();
const scroll = useTemplateRef<ScrollbarInstance>("scroll");

// Reveal a route reached through Back, a deep link, or a different entry point.
// Adjust just Element Plus' native scrolling wrapper, never a viewport ancestor.
watch(
  [() => props.active, () => props.items, scroll],
  async () => {
    await nextTick();
    const wrap = scroll.value?.wrapRef;
    const item = wrap?.querySelector('[aria-current="page"]');
    if (!wrap || !item) return;
    const visible = wrap.getBoundingClientRect();
    const selected = item.getBoundingClientRect();
    if (selected.top < visible.top)
      scroll.value?.setScrollTop(wrap.scrollTop - (visible.top - selected.top));
    else if (selected.bottom > visible.bottom)
      scroll.value?.setScrollTop(wrap.scrollTop + (selected.bottom - visible.bottom));
  },
  { immediate: true, flush: "post" },
);
</script>

<template>
  <nav class="section-nav section-nav-list" :aria-label="label">
    <el-scrollbar
      ref="scroll"
      native
      noresize
      class="section-nav-scroll"
      wrap-class="section-navigation-scroll-body"
      view-class="section-navigation-groups"
    >
      <ul class="section-nav-group-items">
        <li v-for="item in items" :key="item.key">
          <RouterLink
            :to="item.to"
            class="section-nav-link"
            :aria-current="item.key === active ? 'page' : undefined"
            @click="emit('navigate')"
          >
            <span class="section-nav-label">{{ item.label }}</span>
          </RouterLink>
        </li>
      </ul>
    </el-scrollbar>
  </nav>
</template>

<style scoped>
.section-nav-list {
  display: flex;
  min-inline-size: 0;
  min-block-size: 0;
  flex: 1 1 0;
  flex-direction: column;
  overflow: clip;
}

.section-nav-scroll {
  flex: 1 1 0;
  min-block-size: 0;
}

.section-nav-scroll :deep(.section-navigation-scroll-body) {
  overflow: hidden auto;
  overscroll-behavior-y: contain;
}

.section-nav-scroll :deep(.section-navigation-groups) {
  display: flex;
  flex-direction: column;
  gap: 16px;
  padding: 8px;
}

.section-nav-group-items {
  display: grid;
  gap: 2px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.section-nav-link {
  display: flex;
  min-height: 36px;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 0 8px;
  border-radius: var(--radius-control);
  color: var(--ink-secondary);
  font-size: var(--font-size-body);
  font-weight: 400;
  text-decoration: none;
  transition:
    color var(--xiaoai-motion),
    background-color var(--xiaoai-motion);
}

.section-nav-link:hover {
  background: var(--nav-hover);
  color: var(--ink-primary);
}

.section-nav-link[aria-current="page"] {
  background: var(--brand-soft);
  outline: 1px solid var(--selection-border);
  outline-offset: -1px;
  color: var(--ink-heading);
  font-weight: 600;
}

.section-nav-link:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: -2px;
}

.section-nav-label {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

@media (width < 768px) {
  .section-nav-scroll :deep(.section-navigation-groups) {
    padding: 8px 16px max(16px, env(safe-area-inset-bottom));
  }

  .section-nav-link {
    min-height: var(--list-row-height);
  }
}
</style>
