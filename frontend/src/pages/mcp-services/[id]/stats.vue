<route lang="yaml">
meta:
  admin: true
</route>

<script setup lang="ts">
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import SegmentedTabs from "~/components/common/SegmentedTabs.vue";
import McpAuditPanel from "~/components/mcp-service/McpAuditPanel.vue";
import UsageStatsTab from "~/components/mcp-service/UsageStatsTab.vue";
import { useQueryField } from "~/composables/useWorkspaceRoute";

defineOptions({ inheritAttrs: false });
const props = withDefaults(defineProps<{ serviceId: string; canReadAudit?: boolean }>(), {
  canReadAudit: false,
});

const { t } = useI18n();
const view = useQueryField("view");
const tabs = computed(() => [
  { key: "overview", label: t("mcpService.stats.viewOverview") },
  ...(props.canReadAudit ? [{ key: "audit", label: t("mcpService.tab.audit") }] : []),
]);
// The audit view is only reachable for administrators and the service creator.
const activeView = computed({
  get: () => (view.value === "audit" && props.canReadAudit ? "audit" : "overview"),
  set: (value: string) => {
    view.value = value === "audit" ? "audit" : "";
  },
});
</script>

<template>
  <div class="stats-workspace">
    <SegmentedTabs
      v-if="tabs.length > 1"
      v-model="activeView"
      :tabs="tabs"
      class="stats-view-switch"
      :aria-label="t('mcpService.tab.usageStats')"
    />
    <McpAuditPanel v-if="activeView === 'audit'" :service-id="serviceId" />
    <UsageStatsTab v-else :service-id="serviceId" />
  </div>
</template>

<style scoped>
.stats-workspace {
  display: flex;
  flex: 1 1 0;
  min-block-size: 0;
  min-inline-size: 0;
  flex-direction: column;
  gap: 16px;
}

.stats-view-switch {
  flex: none;
  width: max-content;
  max-width: 100%;
}
</style>
