<script setup lang="ts">
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import type { StatusTone } from "~/components/common/StatusBadge.vue";

export interface DiffSummaryItem {
  label: string;
  detail?: string;
  added?: string[];
  modified?: string[];
  deleted?: string[];
}

const props = withDefaults(
  defineProps<{
    items: DiffSummaryItem[];
    /** Maximum number of items shown before the remainder is summarized; 0 shows every item. */
    limit?: number;
    /** Optional heading above the list, used in the publish popover. */
    title?: string;
  }>(),
  { limit: 0, title: "" },
);

const { t } = useI18n();

const CHANGE_KINDS = [
  { key: "added", label: "mcpService.changeAdded", tone: "success" },
  { key: "modified", label: "mcpService.changeModified", tone: "warning" },
  { key: "deleted", label: "mcpService.changeDeleted", tone: "danger" },
] as const satisfies readonly {
  key: "added" | "modified" | "deleted";
  label: string;
  tone: StatusTone;
}[];

const visibleItems = computed(() => {
  if (!props.limit || props.limit <= 0 || props.items.length <= props.limit) {
    return { list: props.items, extra: 0 };
  }
  return { list: props.items.slice(0, props.limit), extra: props.items.length - props.limit };
});
</script>

<template>
  <div class="diff-summary-list flex max-h-[60vh] flex-col gap-2 overflow-y-auto text-xs">
    <div
      v-if="title"
      class="mb-1 border-b border-[var(--ep-border-color-lighter)] pb-1 font-semibold text-[var(--ep-text-color-primary)]"
    >
      {{ title }}
    </div>
    <div
      v-for="item in visibleItems.list"
      :key="item.label"
      class="flex flex-col gap-1.5 border-b border-[var(--ep-border-color-lighter)] pb-2 last:border-0 last:pb-0"
    >
      <div class="flex items-center justify-between gap-2 font-medium">
        <span>{{ item.label }}</span>
        <span v-if="item.detail" class="text-[var(--ep-text-color-secondary)]">{{
          item.detail
        }}</span>
      </div>
      <template v-for="kind in CHANGE_KINDS" :key="kind.key">
        <div v-if="item[kind.key]?.length" class="flex items-start gap-2">
          <StatusBadge :tone="kind.tone">{{ t(kind.label) }}</StatusBadge>
          <span class="min-w-0 break-all font-mono leading-5 text-[var(--ep-text-color-regular)]">
            {{ item[kind.key]?.join(", ") }}
          </span>
        </div>
      </template>
    </div>
    <div v-if="visibleItems.extra > 0" class="text-[var(--ep-text-color-secondary)]">
      {{ t("mcpService.moreChanges", { count: visibleItems.extra }) }}
    </div>
  </div>
</template>
