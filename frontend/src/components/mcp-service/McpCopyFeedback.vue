<script setup lang="ts">
import { useI18n } from "vue-i18n";

defineProps<{ state: "copied" | "failed" | null }>();
const { t } = useI18n();
</script>

<template>
  <p
    class="mcp-copy-feedback"
    role="status"
    :class="{ 'sr-only': !state, 'is-failed': state === 'failed' }"
  >
    {{
      state === "copied"
        ? t("common.copySuccess")
        : state === "failed"
          ? t("mcpService.accessConfig.copyFailedManual")
          : ""
    }}
  </p>
</template>

<style scoped>
.mcp-copy-feedback {
  flex-basis: 100%;
  margin: 0;
  color: var(--ink-secondary);
  font: var(--font-size-support)/1.6 var(--font-sans);
}

.mcp-copy-feedback.is-failed {
  color: color-mix(in srgb, var(--status-danger) 86%, var(--ink-primary));
}
</style>
