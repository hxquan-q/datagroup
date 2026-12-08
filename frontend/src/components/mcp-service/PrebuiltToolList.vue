<script setup lang="ts">
import { computed, defineAsyncComponent, ref } from "vue";
import { ElMessage, ElMessageBox } from "element-plus";
import { Play, Settings } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import McpDraftToolFilterBar from "./McpDraftToolFilterBar.vue";
import McpDraftToolNoMatches from "./McpDraftToolNoMatches.vue";
import { useDraftToolFilters } from "./mcp-draft-tool-filter";
import type { McpToolVO, SqlPolicy } from "~/api/mcp-tool";
import { notifyError } from "~/api/http";
import { updateTool } from "~/api/mcp-tool";

const ExecuteSqlConfigDialog = defineAsyncComponent(() => import("./ExecuteSqlConfigDialog.vue"));
const ToolTestDialog = defineAsyncComponent(() => import("./ToolTestDialog.vue"));

const { t } = useI18n();

const props = defineProps<{ tools: McpToolVO[]; serviceId: string }>();
const emit = defineEmits<{ (e: "refresh"): void }>();

const sqlConfigVisible = ref(false);
const testVisible = ref(false);
const testingTool = ref<McpToolVO | null>(null);
const WRITE_TOOL_TYPES = new Set(["UPDATE_TABLE_INFO", "UPDATE_COLUMN_INFO", "UPSERT_TERM"]);
const GROUP_ORDER = [
  {
    key: "semantic",
    types: ["SEARCH_METADATA", "SEARCH_SEMANTICS", "GET_TABLE_INFO", "LIST_TABLES"],
  },
  { key: "metric", types: ["QUERY_METRIC", "INSPECT_METRIC"] },
  { key: "sql", types: ["EXECUTE_SQL", "EXECUTE_QUERY_BATCH", "GET_SAMPLE_DATA"] },
  { key: "write", types: ["UPDATE_TABLE_INFO", "UPDATE_COLUMN_INFO", "UPSERT_TERM"] },
];

const { search, activation, isFiltered, filteredTools } = useDraftToolFilters(
  () => props.tools,
  (tool) => toolTypeLabel(tool.tool_type),
);

const groupedTools = computed(() =>
  GROUP_ORDER.map((group) => ({
    key: group.key,
    tools: filteredTools.value.filter((tool) => group.types.includes(tool.tool_type)),
  })).filter((group) => group.tools.length),
);

const writeToolCount = computed(
  () => props.tools.filter((tool) => isWriteTool(tool) && tool.enabled).length,
);

function isWriteTool(tool: McpToolVO) {
  return WRITE_TOOL_TYPES.has(tool.tool_type);
}

function allowedSqlOps(tool: McpToolVO): string[] {
  const policy: Partial<SqlPolicy> = tool.config?.sql_policy || {};
  return Object.entries(policy)
    .filter(([, allowed]) => allowed)
    .map(([op]) => op.toUpperCase().replace("ALLOW_", ""));
}

const openTest = (tool: McpToolVO) => {
  testingTool.value = tool;
  testVisible.value = true;
};

const handleToggle = async (tool: McpToolVO) => {
  try {
    if (!tool.enabled && isWriteTool(tool)) {
      await ElMessageBox.confirm(
        t("mcpService.tool.writeEnableConfirm", { name: toolTypeLabel(tool.tool_type) }),
        t("mcpService.tool.writeRiskTitle"),
        {
          type: "warning",
          confirmButtonText: t("common.confirm"),
          cancelButtonText: t("common.cancel"),
        },
      );
    }
    await updateTool(props.serviceId, tool.id, {
      tool_type: tool.tool_type,
      enabled: !tool.enabled,
    });
    tool.enabled = !tool.enabled;
    ElMessage.success(t("common.saveSuccess"));
    emit("refresh");
  } catch (e: any) {
    if (e !== "cancel") notifyError(e, t("common.operationFailed"));
  }
};

const applyReadOnlyPreset = async () => {
  const targets = props.tools.filter((tool) => isWriteTool(tool) && tool.enabled);
  if (!targets.length) {
    ElMessage.info(t("mcpService.tool.readOnlyAlready"));
    return;
  }
  try {
    await ElMessageBox.confirm(
      t("mcpService.tool.readOnlyPresetConfirm", { count: targets.length }),
      t("mcpService.tool.readOnlyPreset"),
      {
        type: "warning",
        confirmButtonText: t("common.confirm"),
        cancelButtonText: t("common.cancel"),
      },
    );
    for (const tool of targets) {
      await updateTool(props.serviceId, tool.id, { tool_type: tool.tool_type, enabled: false });
    }
    ElMessage.success(t("mcpService.tool.readOnlyPresetDone"));
    emit("refresh");
  } catch (e: any) {
    if (e !== "cancel") notifyError(e, t("common.operationFailed"));
  }
};

const handleSqlConfigSaved = () => {
  sqlConfigVisible.value = false;
  emit("refresh");
};

const toolTypeLabel = (status: string) => {
  switch (status) {
    case "SEARCH_METADATA":
      return t("mcpService.tool.type.SEARCH_METADATA");
    case "GET_TABLE_INFO":
      return t("mcpService.tool.type.GET_TABLE_INFO");
    case "LIST_TABLES":
      return t("mcpService.tool.type.LIST_TABLES");
    case "SEARCH_SEMANTICS":
      return t("mcpService.tool.type.SEARCH_SEMANTICS");
    case "QUERY_METRIC":
      return t("mcpService.tool.type.QUERY_METRIC");
    case "INSPECT_METRIC":
      return t("mcpService.tool.type.INSPECT_METRIC");
    case "GET_SAMPLE_DATA":
      return t("mcpService.tool.type.GET_SAMPLE_DATA");
    case "EXECUTE_QUERY_BATCH":
      return t("mcpService.tool.type.EXECUTE_QUERY_BATCH");
    case "EXECUTE_SQL":
      return t("mcpService.tool.type.EXECUTE_SQL");
    case "UPDATE_TABLE_INFO":
      return t("mcpService.tool.type.UPDATE_TABLE_INFO");
    case "UPDATE_COLUMN_INFO":
      return t("mcpService.tool.type.UPDATE_COLUMN_INFO");
    case "UPSERT_TERM":
      return t("mcpService.tool.type.UPSERT_TERM");
    default:
      return status;
  }
};
</script>

<template>
  <ConsoleToolbar class="mb-2">
    <McpDraftToolFilterBar
      v-model:search="search"
      v-model:activation="activation"
      :matches="filteredTools.length"
      :total="tools.length"
    />
    <template #actions>
      <el-button @click="applyReadOnlyPreset">{{ t("mcpService.tool.readOnlyPreset") }}</el-button>
    </template>
  </ConsoleToolbar>
  <p class="mb-3 text-xs text-[var(--ink-secondary)]">
    {{ t("mcpService.tool.writeEnabledCount", { count: writeToolCount }) }}
  </p>
  <McpDraftToolNoMatches v-if="isFiltered && filteredTools.length === 0" />

  <PageSection
    v-for="group in groupedTools"
    :key="group.key"
    :title="t(`mcpService.tool.groups.${group.key}`)"
    :level="3"
  >
    <div class="console-card-grid">
      <div v-for="tool in group.tools" :key="tool.id" class="console-card">
        <div class="min-w-0 flex-1">
          <div class="mb-1 flex items-center gap-2">
            <span class="console-card-title truncate" :title="toolTypeLabel(tool.tool_type)">{{
              toolTypeLabel(tool.tool_type)
            }}</span>
            <ListCellText :value="tool.name" mono />
            <StatusBadge v-if="isWriteTool(tool)" tone="danger">
              {{ t("mcpService.tool.writeBadge") }}
            </StatusBadge>
          </div>
          <p class="console-card-description" :title="tool.description">{{ tool.description }}</p>

          <div
            v-if="tool.tool_type === 'EXECUTE_SQL' && tool.config"
            class="console-cell-scroll mt-2 text-xs text-[var(--ep-text-color-secondary)]"
            tabindex="0"
            :aria-label="t('mcpService.tool.allowedOps')"
          >
            <span class="flex items-center gap-1">
              {{ t("mcpService.tool.allowedOps") }}:
              <StatusBadge v-for="op in allowedSqlOps(tool)" :key="op">{{ op }}</StatusBadge>
            </span>
            <span class="text-[var(--ep-border-color)]">|</span>
            <span
              >{{ t("mcpService.tool.maxRows") }}: {{ (tool.config as any).max_rows ?? 1000 }}</span
            >
            <span class="text-[var(--ep-border-color)]">|</span>
            <span
              >{{ t("mcpService.tool.timeout") }}: {{ (tool.config as any).timeout ?? 30 }}s</span
            >
          </div>
        </div>

        <div class="console-card-actions">
          <el-button
            v-if="tool.tool_type === 'EXECUTE_SQL'"
            link
            type="primary"
            :icon="Settings"
            :aria-label="t('common.config')"
            @click="sqlConfigVisible = true"
          />
          <el-button
            link
            type="primary"
            :icon="Play"
            :disabled="!tool.enabled"
            :aria-label="t('common.test')"
            @click="openTest(tool)"
          />
          <el-switch :model-value="tool.enabled" @change="handleToggle(tool)" />
        </div>
      </div>
    </div>
  </PageSection>

  <ExecuteSqlConfigDialog
    v-if="sqlConfigVisible"
    v-model="sqlConfigVisible"
    :service-id="props.serviceId"
    :tool="tools.find((item) => item.tool_type === 'EXECUTE_SQL')!"
    @saved="handleSqlConfigSaved"
  />

  <ToolTestDialog
    v-if="testingTool"
    v-model:visible="testVisible"
    :service-id="props.serviceId"
    :tool="testingTool!"
    :label="toolTypeLabel(testingTool.tool_type)"
  />
</template>
