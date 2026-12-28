<script setup lang="ts">
import { Switch } from "~/components/ui/switch";
import { useI18n } from "vue-i18n";
import { Play } from "@lucide/vue";
import { Button } from "~/components/ui/button";

defineProps<{ toolLabel: string; enabled: boolean }>();
const emit = defineEmits<{ openTest: []; toggle: [] }>();
const { t } = useI18n();
</script>

<template>
  <div class="tool-card-actions">
    <p v-if="!enabled" class="tool-test-unavailable">
      {{ t("mcpService.tool.actions.testDisabled") }}
    </p>
    <div class="tool-action-row">
      <Button
        v-if="enabled"
        type="button"
        variant="outline"
        size="sm"
        class="tool-edit-action"
        :aria-label="t('mcpService.tool.actions.testNamed', { name: toolLabel })"
        @click="emit('openTest')"
      >
        <Play :size="15" :stroke-width="1.75" aria-hidden="true" />
        {{ t("mcpService.tool.actions.test") }}
      </Button>
      <slot />
      <div class="tool-draft-switch">
        <Switch
          :model-value="enabled"
          :aria-label="t('mcpService.tool.actions.toggleNamed', { name: toolLabel })"
          :title="t('mcpService.tool.actions.toggleNamed', { name: toolLabel })"
          @update:model-value="emit('toggle')"
        />
      </div>
    </div>
  </div>
</template>

<style scoped>
.tool-card-actions {
  flex: 1 1 100%;
  min-width: 0;
  padding-top: 8px;
  border-top: 1px solid var(--stroke-default);
}
.tool-action-row,
.tool-draft-switch {
  display: flex;
  align-items: center;
  gap: 4px 8px;
}
.tool-action-row {
  flex-wrap: wrap;
}
.tool-test-unavailable,
.tool-draft-switch {
  font-size: var(--font-size-support);
  color: var(--ink-secondary);
}
.tool-test-unavailable {
  margin: 0 0 8px;
}
.tool-draft-switch {
  margin-inline-start: auto;
}
@media (width < 768px) {
  .tool-action-row :deep(.tool-edit-action),
  .tool-draft-switch {
    min-height: 40px;
  }
}
</style>
