<script setup lang="ts">
import { computed, defineAsyncComponent, onMounted, ref } from "vue";
import { ElMessage, ElMessageBox } from "element-plus";
import { useI18n } from "vue-i18n";
import { Coins as Coin } from "@lucide/vue";
import { Pencil, Play, Plus, Search, Trash2 } from "@lucide/vue";
import type { McpToolVO } from "~/api/mcp-tool";
import { updateTool, deleteCustomTool } from "~/api/mcp-tool";
import { notifyError } from "~/api/http";
import { getDataScope } from "~/api/mcp-service";

const CustomToolDialog = defineAsyncComponent(() => import("./CustomToolDialog.vue"));
const ToolTestDialog = defineAsyncComponent(() => import("./ToolTestDialog.vue"));

const { t } = useI18n();

const props = defineProps<{ tools: McpToolVO[]; serviceId: string }>();
const emit = defineEmits<{ (e: "refresh"): void }>();

const searchQuery = ref("");
const dialogVisible = ref(false);
const dialogActivated = ref(false);
const editingTool = ref<McpToolVO | null>(null);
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
    for (const item of resp.items || []) {
      if (item.scope_type === "DATA_SOURCE") {
        dsNameMap.value[item.reference_id] = item.reference_name ?? item.reference_id;
      }
    }
  } catch {
    /* ignore */
  }
});

const filteredTools = computed(() => {
  const q = searchQuery.value.toLowerCase();
  if (!q) return props.tools;
  return props.tools.filter(
    (t) =>
      t.name.toLowerCase().includes(q) ||
      (t.title || "").toLowerCase().includes(q) ||
      (t.description || "").toLowerCase().includes(q),
  );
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

const handleCreate = () => {
  editingTool.value = null;
  dialogActivated.value = true;
  dialogVisible.value = true;
};

const handleEdit = (tool: McpToolVO) => {
  editingTool.value = { ...tool };
  dialogActivated.value = true;
  dialogVisible.value = true;
};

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

const handleDialogSaved = () => {
  dialogVisible.value = false;
  emit("refresh");
};
</script>

<template>
  <div class="flex flex-col gap-3">
    <ConsoleToolbar>
      <div class="toolbar-fields">
        <el-input
          v-model="searchQuery"
          :placeholder="t('mcpService.tool.searchPlaceholder')"
          clearable
          class="search-input"
          :prefix-icon="Search"
        />
        <span class="total">
          {{ t("mcpService.tool.totalCount", { count: props.tools.length }) }}
          <template v-if="searchQuery"
            >，{{ t("mcpService.tool.matchCount", { count: filteredTools.length }) }}</template
          >
        </span>
      </div>
      <template #actions>
        <el-button type="primary" :icon="Plus" @click="handleCreate">
          {{ t("mcpService.tool.addCustom") }}
        </el-button>
      </template>
    </ConsoleToolbar>

    <el-empty
      v-if="filteredTools.length === 0 && searchQuery"
      :description="t('mcpService.tool.emptySearch')"
    />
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
            <el-tag size="small" type="info" class="shrink-0">{{
              t("mcpService.tool.type.PARAMETERIZED_SQL")
            }}</el-tag>
          </div>
          <p class="console-card-description" :title="tool.description">{{ tool.description }}</p>

          <div
            v-if="tool.config"
            class="console-cell-scroll mt-2 text-xs custom-meta-color"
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
            <span class="meta-divider">|</span>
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
            class="tool-action-button"
            :aria-label="t('common.edit')"
            @click="handleEdit(tool)"
          >
            <Pencil :size="16" />
          </el-button>
          <el-button
            link
            class="tool-action-button action-delete"
            :aria-label="t('common.delete')"
            @click="handleDelete(tool)"
          >
            <Trash2 :size="16" />
          </el-button>
          <el-button
            link
            class="tool-action-button"
            :class="{ 'icon-disabled': !tool.enabled }"
            :disabled="!tool.enabled"
            :aria-label="t('common.test')"
            @click="openTest(tool)"
          >
            <Play :size="16" />
          </el-button>
          <el-switch :model-value="tool.enabled" @change="handleToggle(tool)" />
        </div>
      </div>
    </div>

    <CustomToolDialog
      v-if="dialogActivated"
      v-model="dialogVisible"
      :service-id="props.serviceId"
      :tool="editingTool"
      @saved="handleDialogSaved"
    />

    <ToolTestDialog
      v-if="testingTool"
      v-model:visible="testVisible"
      :service-id="props.serviceId"
      :tool="testingTool!"
    />
  </div>
</template>

<style scoped>
.search-input {
  flex: 1 1 180px;
  min-width: 0;
}
.total {
  font-size: 13px;
  color: var(--ep-text-color-secondary);
}
.custom-meta-color {
  color: var(--ep-text-color-secondary);
}
.meta-divider {
  color: var(--ep-border-color);
}
.confirm-badge {
  color: var(--ep-color-warning);
}
.tool-action-button {
  width: 28px;
  height: 28px;
  padding: 0;
  border-radius: 6px;
  color: var(--ep-text-color-secondary);
  transition:
    color 0.15s,
    background-color 0.15s;
}

.tool-action-button :deep(svg) {
  width: 16px;
  height: 16px;
}

.tool-action-button:hover {
  color: var(--ep-color-primary);
  background: var(--ep-color-primary-light-9);
}

.tool-action-button:focus-visible {
  outline: 2px solid var(--ep-color-primary);
  outline-offset: 2px;
}

.tool-action-button.icon-disabled,
.tool-action-button.icon-disabled:hover {
  cursor: not-allowed;
  color: var(--ep-text-color-placeholder);
  background: transparent;
  opacity: 0.45;
}

.action-delete:hover {
  color: var(--ep-color-danger);
  background: var(--ep-color-danger-light-9);
}
</style>
