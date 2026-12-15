<script setup lang="ts">
import { computed, ref, useTemplateRef, watch, watchPostEffect } from "vue";
import { unrefElement, useElementSize } from "@vueuse/core";
import { Ellipsis } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import {
  Breadcrumb,
  BreadcrumbItem,
  BreadcrumbLink,
  BreadcrumbList,
  BreadcrumbPage,
  BreadcrumbSeparator,
} from "~/components/ui/breadcrumb";
import { Button } from "~/components/ui/button";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuTrigger,
} from "~/components/ui/dropdown-menu";
import type { WorkspaceBreadcrumb } from "~/composables/workspaceBreadcrumbs";

const props = defineProps<{ items: WorkspaceBreadcrumb[] }>();
const { t } = useI18n();
const nav = useTemplateRef("nav");
const { width } = useElementSize(nav);
/** Natural width of the full trail, measured while it is rendered uncollapsed; 0 until measured. */
const trailWidth = ref(0);
const collapsible = computed(() => props.items.length >= 4);
const collapsed = computed(() => collapsible.value && trailWidth.value > width.value);
/** Segment widths follow the 390px container query below, so a crossing invalidates the measurement. */
watch([() => props.items, () => width.value < 390], () => {
  trailWidth.value = 0;
});
watchPostEffect(() => {
  if (!collapsible.value || trailWidth.value || !width.value) return;
  const list = unrefElement(nav)?.querySelector('[data-slot="breadcrumb-list"]');
  const last = list?.lastElementChild;
  if (list && last) {
    trailWidth.value = last.getBoundingClientRect().right - list.getBoundingClientRect().left;
  }
});
const segments = computed(() => {
  const entries = props.items.map((item, index) => ({ item, index }));
  if (!collapsed.value) return entries;
  return [entries[0], { index: -1, hidden: entries.slice(1, -2) }, ...entries.slice(-2)];
});
</script>

<template>
  <Breadcrumb ref="nav" :aria-label="t('common.breadcrumbs')" class="workspace-breadcrumbs">
    <BreadcrumbList class="flex-nowrap" :class="{ 'is-full': collapsible && !collapsed }">
      <template v-for="(segment, position) in segments" :key="segment.index">
        <BreadcrumbSeparator v-if="position > 0" class="shrink-0" />
        <BreadcrumbItem v-if="'hidden' in segment" class="shrink-0">
          <DropdownMenu>
            <DropdownMenuTrigger as-child>
              <Button
                variant="ghost"
                size="icon-sm"
                type="button"
                class="breadcrumb-overflow"
                :aria-label="t('layout.header.moreBreadcrumbs')"
                :title="t('layout.header.moreBreadcrumbs')"
              >
                <Ellipsis :size="15" :stroke-width="1.75" aria-hidden="true" />
              </Button>
            </DropdownMenuTrigger>
            <DropdownMenuContent align="start" class="crumb-menu">
              <template v-for="{ item, index } in segment.hidden" :key="index">
                <DropdownMenuItem v-if="item.to" as-child>
                  <RouterLink :to="item.to"
                    ><span class="min-w-0 truncate" :title="item.label">{{
                      item.label
                    }}</span></RouterLink
                  >
                </DropdownMenuItem>
                <DropdownMenuItem v-else disabled>{{ item.label }}</DropdownMenuItem>
              </template>
            </DropdownMenuContent>
          </DropdownMenu>
        </BreadcrumbItem>
        <BreadcrumbItem
          v-else
          class="crumb-segment"
          :class="{ 'is-current': position === segments.length - 1 }"
        >
          <BreadcrumbLink v-if="segment.item.to" as-child>
            <RouterLink :to="segment.item.to" :title="segment.item.label">{{
              segment.item.label
            }}</RouterLink>
          </BreadcrumbLink>
          <BreadcrumbPage
            v-else-if="position === segments.length - 1"
            :title="segment.item.label"
            >{{ segment.item.label }}</BreadcrumbPage
          >
          <span v-else class="crumb-label" :title="segment.item.label">{{
            segment.item.label
          }}</span>
        </BreadcrumbItem>
      </template>
    </BreadcrumbList>
  </Breadcrumb>
</template>

<style scoped>
.workspace-breadcrumbs {
  min-width: 0;
  container-type: inline-size;
}
/* The trail is measured right after it renders, so its layout takes new styles immediately. */
.workspace-breadcrumbs :deep([data-slot="breadcrumb-list"]),
.workspace-breadcrumbs :deep([data-slot="breadcrumb-list"] > li) {
  transition-property: none;
}
.crumb-segment {
  min-width: 0;
  max-width: 11rem;
  flex-shrink: 1;
}
.crumb-segment.is-current {
  max-width: 24rem;
  flex-shrink: 0.5;
  color: var(--ink-heading);
}
/* A collapsible trail shows in full only at its natural width, so overflow means collapse. */
.is-full > .crumb-segment {
  flex-shrink: 0;
}
.crumb-segment.is-current :deep([data-slot="breadcrumb-page"]) {
  color: var(--ink-heading);
  font-weight: 600;
}
.crumb-segment :deep(a) {
  color: var(--ink-secondary);
  transition: color var(--xiaoai-motion);
}
.crumb-segment :deep(a:hover) {
  color: var(--ink-heading);
}
.crumb-segment :deep(a:focus-visible) {
  outline: 2px solid var(--focus-ring);
  outline-offset: -1px;
}
.crumb-label {
  overflow: hidden;
  color: var(--ink-secondary);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.crumb-menu {
  max-width: min(18rem, calc(100vw - 24px));
}
@container (width < 390px) {
  .workspace-breadcrumbs :deep([data-slot="breadcrumb-list"]) {
    gap: 4px;
  }
  .breadcrumb-overflow {
    min-width: 30px;
    min-height: 30px;
  }
  .crumb-segment {
    max-width: 7rem;
  }
  .crumb-segment.is-current {
    max-width: 12rem;
  }
}
</style>
