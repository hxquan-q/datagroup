<script setup lang="ts">
import { defineAsyncComponent, onMounted, ref } from "vue";
import { ElMessage, ElMessageBox } from "element-plus";
import { useI18n } from "vue-i18n";
import { useRoute, useRouter } from "vue-router";
import { Coins as Coin } from "@lucide/vue";
import { Pencil, Play, Plus, Trash2 } from "@lucide/vue";
import type { McpToolVO } from "~/api/mcp-tool";
import { updateTool, deleteCustomTool } from "~/api/mcp-tool";
import { notifyError } from "~/api/http";
import McpDraftToolFilterBar from "./McpDraftToolFilterBar.vue";
import McpDraftToolNoMatches from "./McpDraftToolNoMatches.vue";
import { useDraftToolFilters } from "./mcp-draft-tool-filter";
import { getDataScope } from "~/api/mcp-service";

const ToolTestDialog = defineAsyncComponent(() => import("./ToolTestDialog.vue"));

const { t } = useI18n();
const route = useRoute();
const router = useRouter();

const props = defineProps<{ tools: McpToolVO[]; serviceId: string }>();
const emit = defineEmits<{ (e: "refresh"): void }>();

const { search, activation, isFiltered, filteredTools } = useDraftToolFilters(() => props.tools);
const dsNameMap = ref<Record<string, string>>({});
const testVisible = ref(false);
const testingTool = ref<McpToolVO | null>(null);
const openTest = (tool: McpToolVO) => {
  testingTool.value = tool;
  testVisible.value = true;
};

onMounted(async () => {
  try {
    const resp = await getDataScope(props.serviceId);
    for (const source of resp.resolved_data_sources) {
      dsNameMap.value[source.id] = source.name;
    }
  } catch {
    // Display names only; without them the tool card shows the raw data source ID.
  }
});

const handleToggle = async (tool: McpToolVO) => {
  try {
    await updateTool(props.serviceId, tool.id, {
      tool_type: tool.tool_type,
      enabled: !tool.enabled,
    });
    ElMessage.success(t("common.saveSuccess"));
    emit("refresh");
  } catch (e: any) {
    notifyError(e, t("common.operationFailed"));
  }
};

const openEditor = (toolId: string) =>
  router.push({
    path: `/mcp-services/${encodeURIComponent(props.serviceId)}/tools/${encodeURIComponent(toolId)}`,
    query: route.query,
  });

const handleDelete = async (tool: McpToolVO) => {
  try {
    await ElMessageBox.confirm(t("mcpService.tool.deleteConfirm"), t("common.warning"), {
      confirmButtonText: t("common.confirm"),
      cancelButtonText: t("common.cancel"),
      type: "warning",
    });
    await deleteCustomTool(props.serviceId, tool.id);
    ElMessage.success(t("common.deleteSuccess"));
    emit("refresh");
  } catch (e: any) {
    notifyError(e, t("common.operationFailed"));
  }
};
</script>

<template>
  <div class="flex flex-col gap-3">
    <ConsoleToolbar>
      <McpDraftToolFilterBar
        v-model:search="search"
        v-model:activation="activation"
        :matches="filteredTools.length"
        :total="tools.length"
      />
      <template #actions>
        <el-button :icon="Plus" @click="openEditor('new')">
          {{ t("mcpService.tool.addCustom") }}
        </el-button>
      </template>
    </ConsoleToolbar>

    <McpDraftToolNoMatches v-if="isFiltered && filteredTools.length === 0" />
    <el-empty
      v-else-if="filteredTools.length === 0"
      :description="t('mcpService.tool.emptyCustom')"
    />

    <div v-else class="console-card-grid">
      <div v-for="tool in filteredTools" :key="tool.id" class="console-card">
        <div class="flex-1 min-w-0">
          <div class="flex items-center gap-2 mb-1">
            <span class="console-card-title truncate" :title="tool.title || tool.name">{{
              tool.title || tool.name
            }}</span>
            <ListCellText :value="tool.name" mono />
            <StatusBadge>{{ t("mcpService.tool.type.PARAMETERIZED_SQL") }}</StatusBadge>
          </div>
          <p class="console-card-description" :title="tool.description">{{ tool.description }}</p>

          <div
            v-if="tool.config"
            class="console-cell-scroll mt-2 text-xs text-[var(--ep-text-color-secondary)]"
            tabindex="0"
            :aria-label="t('common.detail')"
          >
            <span class="flex items-center gap-1">
              <el-icon><Coin /></el-icon>
              {{
                dsNameMap[(tool.config as any).data_source_id] ||
                (tool.config as any).data_source_id
              }}
            </span>
            <span class="text-[var(--ep-border-color)]">|</span>
            <span class="flex items-center gap-1">
              {{
                t("mcpService.tool.paramCount", {
                  count: (tool.config as any).parameters?.length ?? 0,
                })
              }}
            </span>
          </div>
        </div>

        <div class="console-card-actions">
          <el-button
            link
            type="primary"
            :icon="Pencil"
            :aria-label="t('common.edit')"
            @click="openEditor(tool.id)"
          />
          <el-button
            link
            type="danger"
            :icon="Trash2"
            :aria-label="t('common.delete')"
            @click="handleDelete(tool)"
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

    <ToolTestDialog
      v-if="testingTool"
      v-model:visible="testVisible"
      :service-id="props.serviceId"
      :tool="testingTool!"
    />
  </div>
</template>
