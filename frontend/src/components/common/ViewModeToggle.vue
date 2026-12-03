<script setup lang="ts">
import { useI18n } from "vue-i18n";
import { LayoutGrid, Table2 } from "@lucide/vue";

defineProps<{
  modelValue: "table" | "cards";
}>();

const emit = defineEmits<{
  "update:modelValue": [value: "table" | "cards"];
}>();

const { t } = useI18n();
</script>

<template>
  <div class="view-toggle" role="group" :aria-label="t('common.viewToggle')">
    <button
      type="button"
      class="view-toggle-btn"
      :class="{ active: modelValue === 'table' }"
      :aria-label="t('common.viewTable')"
      :aria-pressed="modelValue === 'table'"
      :title="t('common.viewTable')"
      @click="emit('update:modelValue', 'table')"
    >
      <Table2 :size="16" />
    </button>
    <button
      type="button"
      class="view-toggle-btn"
      :class="{ active: modelValue === 'cards' }"
      :aria-label="t('common.viewCards')"
      :aria-pressed="modelValue === 'cards'"
      :title="t('common.viewCards')"
      @click="emit('update:modelValue', 'cards')"
    >
      <LayoutGrid :size="16" />
    </button>
  </div>
</template>

<style scoped>
.view-toggle {
  display: inline-flex;
  gap: 2px;
  padding: 3px;
  border-radius: var(--radius-pill);
  background: var(--surface-subtle);
}

.view-toggle-btn {
  display: inline-flex;
  width: 30px;
  height: 26px;
  align-items: center;
  justify-content: center;
  border: none;
  border-radius: var(--radius-pill);
  background: transparent;
  color: var(--ink-secondary);
  cursor: pointer;
  transition:
    background var(--xiaoai-motion),
    box-shadow var(--xiaoai-motion),
    color var(--xiaoai-motion);
}

.view-toggle-btn:hover {
  color: var(--ink-primary);
}

.view-toggle-btn.active {
  background: var(--surface-default);
  box-shadow: var(--shadow-segment);
  color: var(--ink-primary);
}

.view-toggle-btn:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: 2px;
}

@media (width < 768px) {
  .view-toggle-btn {
    width: 34px;
    height: 32px;
  }
}
</style>
