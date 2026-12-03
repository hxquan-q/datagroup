<script setup lang="ts">
import { computed } from "vue";
import { ElMessage, ElMessageBox } from "element-plus";
import { useI18n } from "vue-i18n";
import { useRoute, useRouter } from "vue-router";
import { Plus, Search, SquarePen as Edit, Trash2 as Delete } from "@lucide/vue";
import type { McpPromptVO } from "~/api/mcp-prompt";
import { notifyError } from "~/api/http";
import { useQueryState } from "~/composables/useWorkspaceRoute";
import { updatePrompt, deletePrompt } from "~/api/mcp-prompt";

const { t } = useI18n();
const route = useRoute();
const router = useRouter();
const props = defineProps<{ prompts: McpPromptVO[]; serviceId: string }>();
const emit = defineEmits<{ (e: "refresh"): void }>();

const { q: searchQuery } = useQueryState("prompt", { q: "" });

const filteredPrompts = computed(() => {
  const q = searchQuery.value.toLowerCase();
  if (!q) return props.prompts;
  return props.prompts.filter(
    (p) => p.name.toLowerCase().includes(q) || (p.description || "").toLowerCase().includes(q),
  );
});

const handleToggle = async (prompt: McpPromptVO) => {
  try {
    await updatePrompt(props.serviceId, prompt.id, {
      name: prompt.name,
      content: prompt.content,
      enabled: !prompt.enabled,
      parameters: prompt.parameters,
    });
    prompt.enabled = !prompt.enabled;
    ElMessage.success(t("common.saveSuccess"));
    emit("refresh");
  } catch (e: any) {
    notifyError(e, t("common.operationFailed"));
  }
};

const openEditor = (promptId: string) =>
  router.push({
    path: `/mcp-services/${encodeURIComponent(props.serviceId)}/prompts/${encodeURIComponent(promptId)}`,
    query: route.query,
  });

const handleDelete = async (prompt: McpPromptVO) => {
  try {
    await ElMessageBox.confirm(
      t("mcpService.prompt.deleteConfirm", { name: prompt.name }),
      t("common.warning"),
      {
        confirmButtonText: t("common.confirm"),
        cancelButtonText: t("common.cancel"),
        type: "warning",
      },
    );
    await deletePrompt(props.serviceId, prompt.id);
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
      <div class="toolbar-fields">
        <el-input
          v-model="searchQuery"
          :placeholder="t('mcpService.prompt.searchPlaceholder')"
          clearable
          class="search-input"
          :prefix-icon="Search"
        />
        <span class="text-xs text-[var(--ep-text-color-secondary)]">{{
          t("mcpService.prompt.totalCount", { count: props.prompts.length })
        }}</span>
      </div>
      <template #actions>
        <el-button :icon="Plus" @click="openEditor('new')">{{
          t("mcpService.prompt.addPrompt")
        }}</el-button>
      </template>
    </ConsoleToolbar>

    <el-empty
      v-if="filteredPrompts.length === 0 && searchQuery"
      :description="t('mcpService.prompt.emptySearch')"
    />
    <el-empty
      v-else-if="filteredPrompts.length === 0"
      :description="t('mcpService.prompt.empty')"
    />

    <div v-else class="console-card-grid">
      <div v-for="prompt in filteredPrompts" :key="prompt.id" class="console-card">
        <div class="flex-1 min-w-0">
          <div class="flex items-center gap-2 mb-1">
            <span class="console-card-title truncate" :title="prompt.name">{{ prompt.name }}</span>
            <span class="shrink-0 text-xs text-[var(--ep-text-color-secondary)]">{{
              t("mcpService.prompt.paramCount", { count: prompt.parameters?.length ?? 0 })
            }}</span>
          </div>
          <p class="console-card-description" :title="prompt.description">
            {{ prompt.description }}
          </p>
        </div>
        <div class="console-card-actions">
          <el-button
            link
            type="primary"
            :icon="Edit"
            :aria-label="t('common.edit')"
            @click="openEditor(prompt.id)"
          />
          <el-button
            link
            type="danger"
            :icon="Delete"
            :aria-label="t('common.delete')"
            @click="handleDelete(prompt)"
          />
          <el-switch :model-value="prompt.enabled" @change="handleToggle(prompt)" />
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.search-input {
  flex: 1 1 180px;
  min-width: 0;
}
</style>
