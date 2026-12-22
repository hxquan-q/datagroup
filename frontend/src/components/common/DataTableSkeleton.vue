<script setup lang="ts">
import { useI18n } from "vue-i18n";
import { Skeleton } from "~/components/ui/skeleton";

const props = defineProps<{ label?: string }>();
const { t } = useI18n();
</script>

<template>
  <div
    class="data-table-skeleton"
    role="status"
    aria-busy="true"
    :aria-label="props.label || t('common.loading')"
  >
    <span class="sr-only">{{ props.label || t("common.loading") }}</span>
    <div class="data-table-skeleton-header" aria-hidden="true">
      <Skeleton class="h-3 w-[18%]" />
      <Skeleton class="h-3 w-[14%]" />
      <Skeleton class="h-3 w-[16%]" />
      <Skeleton class="h-3 w-[10%]" />
    </div>
    <div v-for="row in 12" :key="row" class="data-table-skeleton-row" aria-hidden="true">
      <Skeleton class="h-3.5 w-[28%]" />
      <Skeleton class="h-3.5 w-[20%]" />
      <Skeleton class="h-3.5 w-[18%]" />
      <Skeleton class="h-3.5 w-[12%]" />
    </div>
  </div>
</template>

<style scoped>
.data-table-skeleton {
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 160px;
  overflow: hidden;
}

.data-table-skeleton-header {
  display: flex;
  flex-shrink: 0;
  align-items: center;
  gap: 24px;
  height: 36px;
  padding: 0 16px;
  border-block-end: 1px solid var(--stroke-default);
  background: var(--surface-subtle);
}

.data-table-skeleton-row {
  display: flex;
  flex: none;
  align-items: center;
  gap: 24px;
  height: var(--list-row-height, 44px);
  padding: 0 16px;
  border-block-end: 1px solid var(--stroke-default);
}

@media (prefers-reduced-motion: reduce) {
  .data-table-skeleton :deep(.animate-pulse) {
    animation: none;
  }
}
</style>
