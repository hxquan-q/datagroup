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
  padding: 2px;
  border: 1px solid var(--ep-border-color-lighter);
  border-radius: 8px;
}

.view-toggle-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 30px;
  height: 28px;
  border: none;
  border-radius: 6px;
  background: transparent;
  color: var(--ep-text-color-secondary);
  cursor: pointer;
  transition:
    background 0.15s ease,
    color 0.15s ease;
}

.view-toggle-btn:hover {
  color: var(--ep-color-primary);
}

.view-toggle-btn.active {
  background: var(--ep-color-primary-light-9);
  color: var(--ep-color-primary);
}
</style>
