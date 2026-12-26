<script setup lang="ts">
import { computed } from "vue";
import { useI18n } from "vue-i18n";

const props = defineProps<{ status: string }>();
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
</script>

<template>
  <StatusBadge :tone="current.tone">{{ t(current.label) }}</StatusBadge>
</template>
