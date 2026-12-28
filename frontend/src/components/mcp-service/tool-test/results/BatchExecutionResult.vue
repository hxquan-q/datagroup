<script setup lang="ts">
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import SqlViewer from "~/components/common/editors/SqlViewer.vue";
import { Button } from "~/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "~/components/ui/collapsible";
import type { BatchExecution } from "~/api/mcp-tool-test";

const props = defineProps<{ data: BatchExecution }>();
const { t } = useI18n();

const succeeded = computed(() => props.data.steps.filter((step) => step.success).length);
const failed = computed(() => props.data.steps.length - succeeded.value);
const summaryType = computed(() => {
  if (failed.value === 0) return "success";
  return succeeded.value === 0 ? "danger" : "warning";
});
</script>

<template>
  <div class="batch-result flex flex-col gap-4">
    <StatusBadge role="status" :tone="summaryType">{{
      t("mcpService.toolTest.batchSummary", {
        total: data.steps.length,
        succeeded,
        failed,
      })
    }}</StatusBadge>
    <Collapsible v-for="(step, i) in data.steps" :key="i" class="min-w-0">
      <div class="step-header">
        <StatusBadge :tone="step.success ? 'success' : 'danger'">
          {{ t("mcpService.toolTest.batchStep", { index: i + 1 }) }} ·
          {{ step.success ? t("mcpService.release.pass") : t("mcpService.toolTest.failed") }}
        </StatusBadge>
        <span class="step-sql font-mono">{{ step.sql.slice(0, 120) }}</span>
        <CollapsibleTrigger v-if="step.error || !step.execution" as-child>
          <Button type="button" variant="link" size="sm">
            {{ t("mcpService.toolTest.stepSql", { index: i + 1 }) }}
          </Button>
        </CollapsibleTrigger>
      </div>
      <CollapsibleContent>
        <SqlViewer :value="step.sql" :label="t('mcpService.toolTest.stepSql', { index: i + 1 })" />
      </CollapsibleContent>
      <pre v-if="step.error" class="step-error">{{ step.error }}</pre>
      <SqlExecutionResult v-else-if="step.execution" :data="step.execution" />
    </Collapsible>
  </div>
</template>

<style scoped>
.step-header {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 6px;
}
.step-sql {
  flex: 1 1 0;
  min-width: 0;
  font-size: var(--font-size-support);
  color: var(--ep-text-color-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.step-error {
  font-family: monospace;
  font-size: var(--font-size-support);
  color: var(--ep-color-danger);
  background: var(--ep-color-danger-light-9);
  border-radius: var(--radius-control);
  padding: 8px 10px;
  white-space: pre-wrap;
}
</style>
