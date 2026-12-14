<script setup lang="ts">
import { computed } from "vue";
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
const segments = computed(() => {
  const entries = props.items.map((item, index) => ({ item, index }));
  if (entries.length < 4) return entries;
  return [entries[0], { index: -1, hidden: entries.slice(1, -2) }, ...entries.slice(-2)];
});
</script>

<template>
  <Breadcrumb :aria-label="t('common.breadcrumbs')" class="workspace-breadcrumbs">
    <BreadcrumbList class="flex-nowrap">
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
          <BreadcrumbPage v-else :title="segment.item.label">{{
            segment.item.label
          }}</BreadcrumbPage>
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
