<script setup lang="ts">
import { computed, defineAsyncComponent, ref, watch } from "vue";
import { ElMessage, ElMessageBox } from "element-plus";
import { Settings } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import McpDraftToolFilterBar from "./McpDraftToolFilterBar.vue";
import McpDraftToolNoMatches from "./McpDraftToolNoMatches.vue";
import { useDraftToolFilters } from "./mcp-draft-tool-filter";
import type { McpToolVO, SqlPolicy } from "~/api/mcp-tool";
import { notifyError } from "~/api/http";
import { updateTool } from "~/api/mcp-tool";
import McpToolCatalogCard from "./McpToolCatalogCard.vue";
import McpToolCardActions from "./McpToolCardActions.vue";
import { Button } from "~/components/ui/button";

const ExecuteSqlConfigDialog = defineAsyncComponent(() => import("./ExecuteSqlConfigDialog.vue"));
const ToolTestDialog = defineAsyncComponent(() => import("./ToolTestDialog.vue"));

const { t, te } = useI18n();

const props = defineProps<{ tools: McpToolVO[]; serviceId: string; editable: boolean }>();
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
  {
    key: "sql",
    types: ["EXECUTE_SQL", "EXECUTE_QUERY_BATCH", "GET_SAMPLE_DATA", "SEARCH_OBJECTS"],
  },
  { key: "write", types: ["UPDATE_TABLE_INFO", "UPDATE_COLUMN_INFO", "UPSERT_TERM"] },
  { key: "session", types: ["REPORT_QUERY_SESSION"] },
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

/** The console summary of a built-in tool; the server text is what MCP clients receive. */
function toolDescription(tool: McpToolVO) {
  const key = `mcpService.tool.summary.${tool.tool_type}`;
  return te(key) ? t(key) : tool.description;
}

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
  if (!props.editable || !tool.enabled) return;
  testingTool.value = tool;
  testVisible.value = true;
};
watch(
  () => props.editable,
  (editable) => {
    if (editable) return;
    testVisible.value = false;
    testingTool.value = null;
    sqlConfigVisible.value = false;
  },
);

const handleToggle = async (tool: McpToolVO) => {
  if (!props.editable) return;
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
    if (!props.editable) return;
    await updateTool(props.serviceId, tool.id, {
      tool_type: tool.tool_type,
      enabled: !tool.enabled,
    });
    tool.enabled = !tool.enabled;
    ElMessage.success(t("common.saveSuccess"));
    emit("refresh");
  } catch (e) {
    if (e !== "cancel") notifyError(e, t("common.operationFailed"));
  }
};

const applyReadOnlyPreset = async () => {
  if (!props.editable) return;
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
      if (!props.editable) return;
      await updateTool(props.serviceId, tool.id, { tool_type: tool.tool_type, enabled: false });
    }
    ElMessage.success(t("mcpService.tool.readOnlyPresetDone"));
    emit("refresh");
  } catch (e) {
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
    case "SEARCH_OBJECTS":
      return t("mcpService.tool.type.SEARCH_OBJECTS");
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
    case "REPORT_QUERY_SESSION":
      return t("mcpService.tool.type.REPORT_QUERY_SESSION");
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
    <template v-if="editable" #actions>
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
      <McpToolCatalogCard
        v-for="tool in group.tools"
        :key="tool.id"
        :title="toolTypeLabel(tool.tool_type)"
        :technical-name="tool.name"
        :description="toolDescription(tool)"
        :enabled="tool.enabled"
        :level="4"
        kind="prebuilt"
      >
        <template v-if="isWriteTool(tool)" #classification>
          <StatusBadge variant="tag">{{ t("mcpService.tool.writeBadge") }}</StatusBadge>
        </template>
        <template v-if="tool.tool_type === 'EXECUTE_SQL' && tool.config" #details>
          <div
            class="console-cell-scroll text-xs text-[var(--ep-text-color-secondary)]"
            tabindex="0"
            :aria-label="t('mcpService.tool.allowedOps')"
          >
            <span class="flex items-center gap-1">
              {{ t("mcpService.tool.allowedOps") }}:
              <StatusBadge v-for="op in allowedSqlOps(tool)" :key="op" variant="tag">{{
                op
              }}</StatusBadge>
            </span>
            <span class="text-[var(--ep-border-color)]">|</span>
            <span>{{ t("mcpService.tool.maxRows") }}: {{ tool.config.max_rows ?? 1000 }}</span>
            <span class="text-[var(--ep-border-color)]">|</span>
            <span>{{ t("mcpService.tool.timeout") }}: {{ tool.config.timeout ?? 30 }}s</span>
          </div>
        </template>
        <template v-if="editable" #actions>
          <McpToolCardActions
            :tool-label="toolTypeLabel(tool.tool_type)"
            :enabled="tool.enabled"
            @open-test="openTest(tool)"
            @toggle="handleToggle(tool)"
          >
            <Button
              v-if="tool.tool_type === 'EXECUTE_SQL'"
              type="button"
              variant="ghost"
              size="sm"
              class="tool-edit-action"
              :aria-label="
                t('mcpService.tool.actions.configureNamed', { name: toolTypeLabel(tool.tool_type) })
              "
              @click="sqlConfigVisible = true"
            >
              <Settings :size="15" :stroke-width="1.75" aria-hidden="true" />
              {{ t("mcpService.tool.configExecuteSql") }}
            </Button>
          </McpToolCardActions>
        </template>
      </McpToolCatalogCard>
    </div>
  </PageSection>

  <ExecuteSqlConfigDialog
    v-if="editable && sqlConfigVisible"
    v-model="sqlConfigVisible"
    :service-id="props.serviceId"
    :tool="tools.find((item) => item.tool_type === 'EXECUTE_SQL')!"
    @saved="handleSqlConfigSaved"
  />

  <ToolTestDialog
    v-if="editable && testingTool"
    v-model:visible="testVisible"
    :service-id="props.serviceId"
    :tool="testingTool!"
    :label="toolTypeLabel(testingTool.tool_type)"
  />
</template>
