<script setup lang="ts">
import { nextTick, onMounted, ref, useId, watch } from "vue";
import { useI18n } from "vue-i18n";
import { ChevronDown } from "@lucide/vue";
import type { RouteLocationRaw } from "vue-router";
import { Button } from "~/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "~/components/ui/collapsible";
import McpCopyFeedback from "./McpCopyFeedback.vue";

const props = defineProps<{ connectionTo: RouteLocationRaw; focusOnReturn: boolean }>();
const open = defineModel<boolean>("open", { required: true });
const { t } = useI18n();
const titleId = useId();
const toggleId = useId();
onMounted(async () => {
  if (!props.focusOnReturn) return;
  await nextTick();
  document.getElementById(toggleId)?.focus();
});
const copyState = ref<"copied" | "failed" | null>(null);
watch(open, () => (copyState.value = null));

const discoveryRequest = JSON.stringify({ jsonrpc: "2.0", id: 1, method: "tools/list" }, null, 2);
</script>

<template>
  <Collapsible
    id="mcp-tool-discovery"
    v-model:open="open"
    as="section"
    :aria-labelledby="titleId"
    class="discovery-guide"
  >
    <div class="discovery-head">
      <div class="discovery-intro">
        <h3 :id="titleId" class="discovery-title">{{ t("mcpService.tool.discovery.title") }}</h3>
        <p class="discovery-note">{{ t("mcpService.tool.discovery.description") }}</p>
      </div>
      <CollapsibleTrigger as-child>
        <Button :id="toggleId" type="button" variant="outline" size="sm" class="discovery-toggle">
          {{ t(open ? "mcpService.tool.discovery.hide" : "mcpService.tool.discovery.show") }}
          <ChevronDown
            :size="15"
            :stroke-width="1.75"
            aria-hidden="true"
            :class="{ 'rotate-180': open }"
          />
        </Button>
      </CollapsibleTrigger>
    </div>
    <CollapsibleContent class="discovery-content">
      <p class="discovery-note">
        {{ t("mcpService.tool.discovery.connectHint") }}
        <RouterLink :to="connectionTo" class="surface-link">
          {{ t("mcpService.tool.discovery.connectionLink") }}
        </RouterLink>
      </p>
      <div class="discovery-code">
        <div class="discovery-code-head">
          <span class="discovery-code-label">{{
            t("mcpService.tool.discovery.requestLabel")
          }}</span>
          <CopyButton
            :text="discoveryRequest"
            :label="t('mcpService.tool.discovery.copy')"
            inline-feedback
            @result="(copied) => (copyState = copied ? 'copied' : 'failed')"
          />
          <McpCopyFeedback :state="copyState" />
        </div>
        <pre
          tabindex="0"
          :aria-label="t('mcpService.tool.discovery.requestLabel')"
        ><code>{{ discoveryRequest }}</code></pre>
      </div>
      <p class="discovery-note">{{ t("mcpService.tool.discovery.nextHint") }}</p>
    </CollapsibleContent>
  </Collapsible>
</template>

<style scoped>
.discovery-guide {
  flex-basis: 100%;
  min-width: 0;
  padding-block: 8px 12px;
  border-bottom: 1px solid var(--stroke-default);
}
.discovery-intro {
  min-width: 0;
}
.discovery-head,
.discovery-code-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 4px 12px;
}
.discovery-title {
  margin: 0;
  font-size: var(--font-size-body);
  font-weight: 600;
}
.discovery-note {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  margin: 0;
}
.discovery-content {
  display: grid;
  gap: 10px;
  margin-top: 12px;
}
.discovery-code {
  min-width: 0;
  max-width: 650px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
}
.discovery-code-head {
  padding: 4px 8px 4px 12px;
  border-bottom: 1px solid var(--stroke-default);
}
.discovery-code-label {
  font-size: var(--font-size-support);
  color: var(--ink-secondary);
}
.discovery-code pre {
  margin: 0;
  padding: 8px 12px;
  overflow-x: auto;
  font: var(--font-size-support)/1.55 var(--font-mono);
}
.discovery-code pre code {
  padding: 0;
  background: transparent;
  color: var(--ink-primary);
  font: inherit;
}
@media (width >= 768px) {
  .discovery-guide[data-state="closed"] {
    flex-basis: auto;
    padding: 0;
    border: 0;
  }
  .discovery-guide[data-state="closed"] .discovery-intro {
    display: none;
  }
}
@media (width < 768px) {
  .discovery-toggle,
  .discovery-code :deep(.copy-button) {
    min-height: 40px;
  }
  .discovery-code :deep(.copy-button) {
    min-width: 40px;
  }
}
</style>
