<script setup lang="ts">
import { useI18n } from "vue-i18n";
import { LayoutGrid, Table2 } from "@lucide/vue";
import { RadioGroupItem, RadioGroupRoot } from "reka-ui";
import { Button } from "~/components/ui/button";

const mode = defineModel<"table" | "cards">({ required: true });
const { t } = useI18n();
const options = [
  { value: "table", label: "common.viewTable", icon: Table2 },
  { value: "cards", label: "common.viewCards", icon: LayoutGrid },
] as const;
</script>

<template>
  <RadioGroupRoot
    v-model="mode"
    orientation="horizontal"
    class="view-toggle"
    :aria-label="t('common.viewToggle')"
  >
    <RadioGroupItem v-for="option in options" :key="option.value" as-child :value="option.value">
      <Button
        type="button"
        variant="ghost"
        size="icon-sm"
        class="view-toggle-btn"
        :aria-label="t(option.label)"
        :title="t(option.label)"
        @keydown.enter.prevent="mode = option.value"
      >
        <component :is="option.icon" aria-hidden="true" />
      </Button>
    </RadioGroupItem>
  </RadioGroupRoot>
</template>

<style scoped>
.view-toggle {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  padding: 2px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-default);
}

.view-toggle-btn[data-state="checked"] {
  background: var(--brand-soft);
  color: var(--brand-link);
}

@media (width < 768px) {
  .view-toggle-btn {
    width: var(--list-row-height);
    height: var(--list-row-height);
  }
}
</style>
