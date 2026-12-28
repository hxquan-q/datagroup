<script setup lang="ts">
import { defineAsyncComponent, onMounted, ref, watch } from "vue";
import { toast } from "vue-sonner";
import { confirm } from "~/composables/confirm";
import { useI18n } from "vue-i18n";
import { useRoute, useRouter } from "vue-router";
import { Coins } from "@lucide/vue";
import { Pencil, Plus, Trash2 } from "@lucide/vue";
import type { McpToolVO } from "~/api/mcp-tool";
import { updateTool, deleteCustomTool } from "~/api/mcp-tool";
import { notifyError } from "~/api/http";
import McpDraftToolFilterBar from "./McpDraftToolFilterBar.vue";
import McpDraftToolNoMatches from "./McpDraftToolNoMatches.vue";
import { useDraftToolFilters } from "./mcp-draft-tool-filter";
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

const { search, activation, isFiltered, filteredTools } = useDraftToolFilters(() => props.tools);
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

const handleToggle = async (tool: McpToolVO) => {
  if (!props.editable) return;
  try {
    await updateTool(props.serviceId, tool.id, {
      tool_type: tool.tool_type,
      enabled: !tool.enabled,
    });
    toast.success(t("common.saveSuccess"));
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
    const accepted = await confirm({
      title: t("common.warning"),
      description: t("mcpService.tool.deleteConfirm"),
      tone: "danger",
    });
    if (!accepted || !props.editable) return;
    await deleteCustomTool(props.serviceId, tool.id);
    toast.success(t("common.deleteSuccess"));
    emit("refresh");
  } catch (e) {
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
      <template v-if="editable" #actions>
        <Button type="button" variant="outline" @click="openEditor('new')"
          ><Plus aria-hidden="true" />
          {{ t("mcpService.tool.addCustom") }}
        </Button>
      </template>
    </ConsoleToolbar>

    <McpDraftToolNoMatches v-if="isFiltered && filteredTools.length === 0" />
    <ResourceCardGrid
      v-else
      :count="filteredTools.length"
      :empty="t('mcpService.tool.emptyCustom')"
    >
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
          <StatusBadge variant="tag">{{ t("mcpService.tool.type.PARAMETERIZED_SQL") }}</StatusBadge>
        </template>
        <template v-if="tool.config" #details>
          <div
            class="console-cell-scroll text-xs text-[var(--ep-text-color-secondary)]"
            tabindex="0"
            :aria-label="t('common.detail')"
          >
            <span class="flex items-center gap-1">
              <Coins :size="16" aria-hidden="true" />
              {{ dsNameMap[tool.config.data_source_id ?? ""] || tool.config.data_source_id }}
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
    </ResourceCardGrid>

    <ToolTestDialog
      v-if="editable && testingTool"
      v-model:visible="testVisible"
      :service-id="props.serviceId"
      :tool="testingTool!"
    />
  </div>
</template>
