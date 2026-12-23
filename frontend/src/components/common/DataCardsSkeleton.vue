<script setup lang="ts">
import { useI18n } from "vue-i18n";
import { Skeleton } from "~/components/ui/skeleton";

const props = withDefaults(defineProps<{ label?: string }>(), { label: "" });
const { t } = useI18n();
</script>

<template>
  <div
    class="data-cards-skeleton"
    role="status"
    aria-busy="true"
    :aria-label="props.label || t('common.loading')"
  >
    <span class="sr-only">{{ props.label || t("common.loading") }}</span>
    <div class="data-cards-skeleton-grid" aria-hidden="true">
      <div v-for="card in 9" :key="card" class="data-cards-skeleton-card">
        <Skeleton class="h-4 w-1/3" />
        <div class="data-cards-skeleton-lines">
          <Skeleton class="h-3 w-full" />
          <Skeleton class="h-3 w-4/5" />
        </div>
        <Skeleton class="data-cards-skeleton-tag h-3 w-1/2" />
      </div>
    </div>
  </div>
</template>

<style scoped>
.data-cards-skeleton {
  box-sizing: border-box;
  height: 100%;
  min-height: 200px;
  overflow: hidden;
  padding: 16px;
  align-content: start;
}

.data-cards-skeleton-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 16px;
  align-content: start;
}

.data-cards-skeleton-card {
  display: flex;
  flex-direction: column;
  gap: 10px;
  height: 132px;
  padding: 16px;
  box-sizing: border-box;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-panel);
  background: var(--surface-default);
  box-shadow: none;
}

.data-cards-skeleton-lines {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.data-cards-skeleton-tag {
  margin-block-start: auto;
}

@media (width < 1100px) {
  .data-cards-skeleton-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (width < 768px) {
  .data-cards-skeleton-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}

@media (prefers-reduced-motion: reduce) {
  .data-cards-skeleton :deep(.animate-pulse) {
    animation: none;
  }
}
</style>
