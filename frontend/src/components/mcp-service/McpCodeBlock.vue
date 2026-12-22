<script setup lang="ts">
import { ref, watch } from "vue";
import McpCopyFeedback from "./McpCopyFeedback.vue";

/** A copyable snippet: a caption such as a file path or shell, then the text in monospace. */
const props = defineProps<{ caption: string; text: string; copyLabel: string; wrap?: boolean }>();
const copyState = ref<"copied" | "failed" | null>(null);
watch(
  () => props.text,
  () => (copyState.value = null),
);
</script>

<template>
  <div class="code-block">
    <div class="code-block-heading">
      <code class="code-block-caption">{{ caption }}</code>
      <CopyButton
        :text="text"
        :label="copyLabel"
        inline-feedback
        @result="copyState = $event ? 'copied' : 'failed'"
      />
      <McpCopyFeedback :state="copyState" />
    </div>
    <pre
      tabindex="0"
      :aria-label="caption"
      class="code-block-body"
      :class="{ 'code-block-wrap': wrap }"
    ><code>{{ text }}</code></pre>
  </div>
</template>

<style scoped>
.code-block {
  min-width: 0;
  overflow: hidden;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-default);
}

.code-block-heading {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 6px 12px;
  padding: 6px 8px 6px 12px;
  border-bottom: 1px solid var(--stroke-default);
  background: var(--surface-subtle);
  font-size: var(--font-size-support);
}

.code-block-caption {
  min-width: 0;
  padding: 0;
  overflow-wrap: anywhere;
  background: transparent;
  color: var(--ink-secondary);
  font-family: var(--font-mono);
}

.code-block-body {
  max-width: 100%;
  overflow-x: auto;
  margin: 0;
  padding: 12px;
  background: var(--surface-default);
  font: 12px/1.6 var(--font-mono);
}

.code-block-body code {
  padding: 0;
  background: transparent;
  color: var(--ink-primary);
  font: inherit;
}

.code-block-wrap {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

@media (width < 768px) {
  .code-block-heading :deep(.copy-button) {
    min-width: 40px;
    min-height: 40px;
  }
}
</style>
