<script setup lang="ts">
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import { serviceVersionText } from "./serviceVersion";

const props = defineProps<{ status: string; version?: number }>();
const { t } = useI18n();

const states = {
  PUBLISHED: { label: "mcpService.status.published", tone: "success" },
  DRAFT: { label: "mcpService.status.draft", tone: "neutral" },
  DISABLED: { label: "mcpService.status.disabled", tone: "warning" },
} as const;
const current = computed(() =>
  Object.prototype.hasOwnProperty.call(states, props.status)
    ? states[props.status as keyof typeof states]
    : { label: "mcpService.status.unknown", tone: "neutral" as const },
);
const label = computed(() =>
  props.status === "DISABLED"
    ? serviceVersionText(t, props.status, props.version)
    : t(current.value.label),
);
const validVersion = computed(
  () =>
    Number.isSafeInteger(props.version) &&
    Number(props.version) > 0 &&
    props.status === "PUBLISHED",
);
</script>

<template>
  <span class="inline-flex min-w-0 flex-wrap items-center gap-x-2 gap-y-1">
    <StatusBadge :tone="current.tone" dot>{{ label }}</StatusBadge>
    <span
      v-if="validVersion"
      class="font-mono text-xs text-[var(--ink-secondary)]"
      :title="t('mcpService.directory.activeVersion')"
    >
      v{{ version }}
    </span>
  </span>
</template>
