<script setup lang="ts">
import { ChevronRight } from "@lucide/vue";
import { useMediaQuery } from "@vueuse/core";
import { computed, ref, watch } from "vue";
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
const activeItem = computed(() =>
  props.groups.flatMap((group) => group.items).find((item) => item.key === props.active),
);
watch([phone, () => route.path], () => (open.value = false));
</script>

<template>
  <el-aside v-if="!phone" width="auto" class="section-nav-frame" data-section-navigation-frame>
    <SectionNavList :label="label" :groups="groups" :active="active" show-heading />
  </el-aside>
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
.section-nav-frame.ep-aside {
  display: flex;
  min-inline-size: 0;
  min-block-size: 0;
  flex-direction: column;
  overflow: clip;
  border-inline-end: 1px solid var(--stroke-default);
  background: transparent;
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
