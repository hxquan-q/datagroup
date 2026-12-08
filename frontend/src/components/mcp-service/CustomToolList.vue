<script setup lang="ts">
import { computed, defineAsyncComponent, onMounted, ref, watch } from "vue";
import { ElMessage, ElMessageBox } from "element-plus";
import { useI18n } from "vue-i18n";
import { useRoute, useRouter } from "vue-router";
import { Coins as Coin } from "@lucide/vue";
import { Pencil, Plus, Search, Trash2 } from "@lucide/vue";
import type { McpToolVO } from "~/api/mcp-tool";
import { updateTool, deleteCustomTool } from "~/api/mcp-tool";
import { notifyError } from "~/api/http";
import { useQueryState } from "~/composables/useWorkspaceRoute";
import { getDataScope } from "~/api/mcp-service";
import McpToolCatalogCard from "./McpToolCatalogCard.vue";
import McpToolCardActions from "./McpToolCardActions.vue";
import { Button } from "~/components/ui/button";

const ToolTestDialog = defineAsyncComponent(() => import("./ToolTestDialog.vue"));

const { t } = useI18n();
const route = useRoute();
const router = useRouter();

const props = defineProps<{ tools: McpToolVO[]; serviceId: string; editable: boolean }>();
const emit = defineEmits<{ (e: "refresh"): void }>();

const { q: searchQuery } = useQueryState("tool", { q: "" });
const dsNameMap = ref<Record<string, string>>({});
const testVisible = ref(false);
const testingTool = ref<McpToolVO | null>(null);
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
  },
);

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
  if (!props.editable) return;
  try {
    await updateTool(props.serviceId, tool.id, {
      tool_type: tool.tool_type,
      enabled: !tool.enabled,
    });
    ElMessage.success(t("common.saveSuccess"));
    emit("refresh");
  } catch (e) {
    notifyError(e, t("common.operationFailed"));
  }
};

const openEditor = (toolId: string) => {
  if (!props.editable) return;
  return router.push({
    path: `/mcp-services/${encodeURIComponent(props.serviceId)}/tools/${encodeURIComponent(toolId)}`,
    query: route.query,
  });
};

const handleDelete = async (tool: McpToolVO) => {
  if (!props.editable) return;
  try {
    await ElMessageBox.confirm(t("mcpService.tool.deleteConfirm"), t("common.warning"), {
      confirmButtonText: t("common.confirm"),
      cancelButtonText: t("common.cancel"),
      type: "warning",
    });
    if (!props.editable) return;
    await deleteCustomTool(props.serviceId, tool.id);
    ElMessage.success(t("common.deleteSuccess"));
    emit("refresh");
  } catch (e) {
    notifyError(e, t("common.operationFailed"));
  }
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
        <span class="text-xs text-[var(--ep-text-color-secondary)]">
          {{ t("mcpService.tool.totalCount", { count: props.tools.length }) }}
          <template v-if="searchQuery"
            >，{{ t("mcpService.tool.matchCount", { count: filteredTools.length }) }}</template
          >
        </span>
      </div>
      <template v-if="editable" #actions>
        <el-button :icon="Plus" @click="openEditor('new')">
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
      <McpToolCatalogCard
        v-for="tool in filteredTools"
        :key="tool.id"
        :title="tool.title || tool.name"
        :technical-name="tool.name"
        :description="tool.description"
        :enabled="tool.enabled"
        kind="custom"
      >
        <template #classification>
          <StatusBadge>{{ t("mcpService.tool.type.PARAMETERIZED_SQL") }}</StatusBadge>
        </template>
        <template v-if="tool.config" #details>
          <div
            class="console-cell-scroll text-xs text-[var(--ep-text-color-secondary)]"
            tabindex="0"
            :aria-label="t('common.detail')"
          >
            <span class="flex items-center gap-1">
              <el-icon><Coin /></el-icon>
              {{ dsNameMap[tool.config.data_source_id] || tool.config.data_source_id }}
            </span>
            <span class="text-[var(--ep-border-color)]">|</span>
            <span class="flex items-center gap-1">
              {{
                t("mcpService.tool.paramCount", {
                  count: tool.config.parameters?.length ?? 0,
                })
              }}
            </span>
          </div>
        </template>
        <template v-if="editable" #actions>
          <McpToolCardActions
            :tool-label="tool.title || tool.name"
            :enabled="tool.enabled"
            @open-test="openTest(tool)"
            @toggle="handleToggle(tool)"
          >
            <Button
              type="button"
              variant="ghost"
              size="sm"
              class="tool-edit-action"
              :aria-label="
                t('mcpService.tool.actions.editNamed', { name: tool.title || tool.name })
              "
              @click="openEditor(tool.id)"
            >
              <Pencil :size="15" :stroke-width="1.75" aria-hidden="true" />
              {{ t("common.edit") }}
            </Button>
            <Button
              type="button"
              variant="ghost"
              size="sm"
              class="tool-edit-action text-status-danger hover:text-status-danger"
              :aria-label="
                t('mcpService.tool.actions.deleteNamed', { name: tool.title || tool.name })
              "
              @click="handleDelete(tool)"
            >
              <Trash2 :size="15" :stroke-width="1.75" aria-hidden="true" />
              {{ t("common.delete") }}
            </Button>
          </McpToolCardActions>
        </template>
      </McpToolCatalogCard>
    </div>

    <ToolTestDialog
      v-if="editable && testingTool"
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
</style>
