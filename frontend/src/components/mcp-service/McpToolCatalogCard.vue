<script setup lang="ts">
import { computed, useId } from "vue";
import { useI18n } from "vue-i18n";

const props = withDefaults(
  defineProps<{
    title: string;
    technicalName: string;
    description?: string;
    kind: "prebuilt" | "custom";
    enabled: boolean;
    level?: 3 | 4;
  }>(),
  { level: 3, description: "" },
);
const { t } = useI18n();
const headingId = useId();
const repeatedIdentifier = computed(() => props.title === props.technicalName);
</script>

<template>
  <article class="console-card mcp-tool-card" :aria-labelledby="headingId">
    <header class="tool-card-header">
      <component
        :is="`h${level}`"
        :id="headingId"
        class="console-card-title tool-card-title"
        :class="{ 'tool-card-title--identifier': repeatedIdentifier }"
        :title="title"
      >
        {{ title }}
      </component>
      <code v-if="!repeatedIdentifier" class="tool-card-identifier" :title="technicalName">{{
        technicalName
      }}</code>
      <div class="tool-card-status">
        <StatusBadge variant="tag">{{ t(`mcpService.tool.card.${kind}`) }}</StatusBadge>
        <StatusBadge :tone="enabled ? 'success' : 'warning'">
          {{
            t(enabled ? "mcpService.tool.card.draftEnabled" : "mcpService.tool.card.draftDisabled")
          }}
        </StatusBadge>
        <slot name="classification" />
      </div>
    </header>
    <p v-if="description" class="console-card-description" :title="description">
      {{ description }}
    </p>
    <slot name="details" />
    <div v-if="$slots.actions" class="console-card-actions"><slot name="actions" /></div>
  </article>
</template>

<style scoped>
.mcp-tool-card {
  border-color: var(--stroke-default);
  background: var(--surface-default);
  box-shadow: var(--shadow-card);
  transition:
    border-color var(--xiaoai-motion),
    box-shadow var(--xiaoai-motion);
}
.mcp-tool-card:hover {
  border-color: var(--selection-border);
  box-shadow: var(--shadow-card-hover);
}
.tool-card-header {
  display: grid;
  min-width: 0;
  gap: 4px;
}
.tool-card-title {
  display: -webkit-box;
  overflow: hidden;
  color: var(--ink-heading);
  overflow-wrap: anywhere;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
}
.tool-card-title--identifier,
.tool-card-identifier {
  overflow-wrap: anywhere;
  font-family: var(--font-mono);
}
.tool-card-identifier {
  display: block;
  min-width: 0;
  padding: 0;
  background: transparent;
  color: var(--ink-muted);
  font-size: var(--font-size-support);
  line-height: 1.5;
  white-space: normal;
  user-select: text;
}
.tool-card-status {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 8px;
  padding-top: 4px;
}
@media (width < 768px) {
  .mcp-tool-card {
    padding: 16px;
  }
}
</style>
