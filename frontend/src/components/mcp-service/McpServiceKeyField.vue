<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import { Eye, EyeOff } from "@lucide/vue";
import { Button } from "~/components/ui/button";
import { maskServiceKey } from "./serviceAccess";
import McpCopyFeedback from "./McpCopyFeedback.vue";

const props = defineProps<{ value: string }>();
const revealed = defineModel<boolean>("revealed", { default: false });
const { t } = useI18n();
const masked = computed(() => maskServiceKey(props.value));
const copyState = ref<"copied" | "failed" | null>(null);
watch(
  () => props.value,
  () => (copyState.value = null),
);
</script>

<template>
  <div class="service-key">
    <code v-if="revealed" class="service-key-value">{{ value }}</code>
    <template v-else>
      <code class="service-key-value" aria-hidden="true">{{ masked }}</code>
      <span class="sr-only">{{ t("mcpService.serviceKey.maskedValue") }}</span>
    </template>
    <div class="service-key-actions">
      <Button
        type="button"
        variant="outline"
        size="sm"
        :aria-pressed="revealed"
        @click="revealed = !revealed"
      >
        <component :is="revealed ? EyeOff : Eye" aria-hidden="true" />
        {{ t(revealed ? "mcpService.serviceKey.hide" : "mcpService.serviceKey.show") }}
      </Button>
      <CopyButton
        :text="value"
        :label="t('mcpService.serviceKey.copy')"
        inline-feedback
        @result="copyState = $event ? 'copied' : 'failed'"
      />
    </div>
    <McpCopyFeedback :state="copyState" />
  </div>
</template>

<style scoped>
.service-key {
  display: flex;
  min-width: 0;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.service-key-value {
  min-width: 0;
  padding: 4px 10px;
  overflow-wrap: anywhere;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
  color: var(--ink-primary);
  font-family: var(--font-mono);
  font-size: var(--font-size-support);
  line-height: 20px;
}

.service-key-actions {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

@media (width < 768px) {
  .service-key-actions :deep(button) {
    min-width: 40px;
    min-height: 40px;
  }
}
</style>
