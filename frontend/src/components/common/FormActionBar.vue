<script setup lang="ts">
import { useI18n } from "vue-i18n";
import { CircleAlert } from "@lucide/vue";
import { formatDateTime } from "~/composables/datetime";

defineProps<{ dirty?: boolean; updatedAt?: string | null }>();

const { t } = useI18n();
</script>

<template>
  <div class="form-action-bar">
    <div class="form-action-bar-main">
      <slot />
      <span v-if="dirty" class="form-action-bar-dirty" role="status">
        <CircleAlert :size="14" :stroke-width="1.75" aria-hidden="true" />
        {{ t("common.unsavedChanges") }}
      </span>
    </div>
    <span v-if="updatedAt !== undefined" class="form-action-bar-meta">
      {{ t("common.lastModifiedAt", { time: updatedAt ? formatDateTime(updatedAt) : "-" }) }}
    </span>
  </div>
</template>

<style scoped>
.form-action-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px 16px;
  margin-top: 16px;
}

.form-action-bar-main {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 12px;
}

.form-action-bar-dirty {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  color: var(--ep-color-warning);
  font-size: var(--font-size-support);
  font-weight: 500;
}

.form-action-bar-meta {
  color: var(--ep-text-color-secondary);
  font-size: var(--font-size-support);
  font-variant-numeric: tabular-nums;
}
</style>
