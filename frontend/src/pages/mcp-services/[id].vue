<route lang="yaml">
meta:
  activeMenu: /mcp-services
</route>

<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import { useRoute, useRouter } from "vue-router";
import { ElMessage, ElMessageBox } from "element-plus";
import { useI18n } from "vue-i18n";
import { Info as InfoFilled } from "@lucide/vue";
import { Power, PowerOff, Rocket } from "@lucide/vue";
import type { McpServiceDiffVO, McpServiceVO } from "~/api/mcp-service";
import {
  disableMcpService,
  enableMcpService,
  getMcpService,
  getMcpServiceDiff,
  publishMcpService,
  updateMcpService,
} from "~/api/mcp-service";
import { notifyError } from "~/api/http";
import { listPrompts } from "~/api/mcp-prompt";
import DiffSummaryList from "~/components/mcp-service/DiffSummaryList.vue";
import PublishHealthCheck from "~/components/mcp-service/PublishHealthCheck.vue";
import McpAccessConfigCard from "~/components/mcp-service/McpAccessConfigCard.vue";
import { formatDateTime } from "~/composables/datetime";
import { useDetailTabs, workspaceListLocation } from "~/composables/useWorkspaceRoute";
import { assistantAccess } from "~/api/assistantChat";
import { useAuthStore } from "~/stores/auth";

const { t } = useI18n();
const route = useRoute("/mcp-services/[id]");
const router = useRouter();
const auth = useAuthStore();
const admin = ref(false);
void assistantAccess()
  .then((access) => (admin.value = access.admin))
  .catch(() => {});
const canReadAudit = computed(
  () => admin.value || (!!auth.user?.id && auth.user.id === service.value?.created_by),
);

const serviceId = route.params.id;
const loading = ref(false);
const saving = ref(false);
const service = ref<McpServiceVO | null>(null);
const diff = ref<McpServiceDiffVO | null>(null);
const publishing = ref(false);
const statusChanging = ref(false);
const publishDialogVisible = ref(false);
const releaseNote = ref("");

const formData = ref({
  name: "",
  description: "",
});

const promptCount = ref(0);

const tabs = computed(() => [
  { key: "basic", label: t("mcpService.tab.basic") },
  { key: "scope", label: t("mcpService.tab.dataScope") },
  { key: "tools", label: t("mcpService.tab.tools"), badge: service.value?.tool_count ?? 0 },
  { key: "prompts", label: t("mcpService.tab.prompts"), badge: promptCount.value },
  { key: "version", label: t("mcpService.tab.version") },
  { key: "stats", label: t("mcpService.tab.usageStats") },
  ...(canReadAudit.value ? [{ key: "audit", label: t("mcpService.tab.audit") }] : []),
  { key: "playground", label: t("mcpService.tab.playground") },
]);

const breadcrumbs = computed(() => [
  { label: t("mcpService.title"), to: workspaceListLocation("/mcp-services", route.query) },
  { label: service.value?.name || serviceId },
]);

const statusLabel = (status?: string) => {
  switch (status) {
    case "DRAFT":
      return t("mcpService.status.draft");
    case "PUBLISHED":
      return t("mcpService.status.published");
    case "DISABLED":
      return t("mcpService.status.disabled");
    default:
      return status || "";
  }
};

const isDirty = computed(
  () =>
    !!service.value &&
    (formData.value.name !== service.value.name ||
      formData.value.description.trim() !== (service.value.description || "")),
);

const activeTab = useDetailTabs("/mcp-services", isDirty, () => {
  if (service.value) {
    formData.value = { name: service.value.name, description: service.value.description || "" };
  }
});

const diffSummary = computed(() => {
  const d = diff.value;
  if (!d) return [];
  const items: {
    label: string;
    added?: string[];
    modified?: string[];
    deleted?: string[];
    detail?: string;
  }[] = [];

  if (d.basic_info_changed) {
    items.push({ label: t("mcpService.tab.basic"), detail: t("common.modified") });
  }
  if (d.data_scope_changed) {
    items.push({ label: t("mcpService.tab.dataScope"), detail: t("common.modified") });
  }
  if (d.tools_changed) {
    items.push({
      label: t("mcpService.tab.tools"),
      added: d.added_tools || [],
      modified: d.modified_tools || [],
      deleted: d.deleted_tools || [],
    });
  }
  if (d.prompts_changed) {
    items.push({
      label: t("mcpService.tab.prompts"),
      added: d.added_prompts || [],
      modified: d.modified_prompts || [],
      deleted: d.deleted_prompts || [],
    });
  }
  return items;
});

const loadService = async () => {
  try {
    loading.value = true;
    const data = await getMcpService(serviceId);
    service.value = data;
    formData.value.name = data.name;
    formData.value.description = data.description || "";
  } catch (error) {
    console.error("Failed to load service detail:", error);
    notifyError(error, t("common.loadFailed"));
  } finally {
    loading.value = false;
  }
};

const loadDiff = async () => {
  try {
    diff.value = await getMcpServiceDiff(serviceId);
  } catch (error) {
    console.error("Failed to load service diff:", error);
    notifyError(error, t("common.loadFailed"));
  }
};

const loadPrompts = async () => {
  try {
    const list = await listPrompts(serviceId);
    promptCount.value = list.length;
  } catch (error) {
    console.error("Failed to load prompts count:", error);
    notifyError(error, t("common.loadFailed"));
  }
};

const refreshAll = async () => {
  await Promise.all([loadService(), loadDiff(), loadPrompts()]);
};

const openPublishDialog = () => {
  releaseNote.value = "";
  publishDialogVisible.value = true;
};

const handleHealthNavigate = (tab: string) => {
  publishDialogVisible.value = false;
  activeTab.value = tab;
};

const confirmPublish = async () => {
  try {
    publishing.value = true;
    await publishMcpService(serviceId, { release_note: releaseNote.value.trim() });
    ElMessage.success(
      service.value?.status === "DISABLED"
        ? t("mcpService.publishSuccessDisabled")
        : t("mcpService.publishSuccess"),
    );
    publishDialogVisible.value = false;
    await refreshAll();
  } catch (error: any) {
    console.error("Failed to publish:", error);
    notifyError(error, t("common.operationFailed"));
  } finally {
    publishing.value = false;
  }
};

const handleDisable = async () => {
  try {
    await ElMessageBox.confirm(
      t("mcpService.disableConfirmMsg"),
      t("mcpService.disableConfirmTitle"),
      {
        confirmButtonText: t("common.confirm"),
        cancelButtonText: t("common.cancel"),
        type: "warning",
      },
    );
    statusChanging.value = true;
    await disableMcpService(serviceId);
    ElMessage.success(t("mcpService.disableSuccess"));
    await refreshAll();
  } catch (error: any) {
    console.error("Failed to disable:", error);
    notifyError(error, t("common.operationFailed"));
  } finally {
    statusChanging.value = false;
  }
};

const handleEnable = async () => {
  try {
    statusChanging.value = true;
    await enableMcpService(serviceId);
    ElMessage.success(t("mcpService.enableSuccess"));
    await refreshAll();
  } catch (error: any) {
    console.error("Failed to enable:", error);
    notifyError(error, t("common.operationFailed"));
  } finally {
    statusChanging.value = false;
  }
};

onMounted(async () => {
  await refreshAll();
  if (route.params.id !== serviceId || route.query.publish !== "1") return;
  if (service.value?.status === "DRAFT" || diff.value?.has_changes) openPublishDialog();
  await router.replace({ query: { ...route.query, publish: undefined } });
});

const handleSave = async () => {
  if (!formData.value.name.trim()) {
    ElMessage.warning(t("common.required", { name: t("common.name") }));
    return;
  }
  try {
    saving.value = true;
    await updateMcpService(serviceId, {
      name: formData.value.name.trim(),
      description: formData.value.description.trim() || undefined,
    });
    ElMessage.success(t("common.saveSuccess"));
    await refreshAll();
  } catch (error: any) {
    console.error("Failed to save:", error);
    notifyError(error, t("common.operationFailed"));
  } finally {
    saving.value = false;
  }
};
</script>

<template>
  <div
    v-loading="loading"
    class="mcp-detail-page flex min-h-0 flex-1 flex-col gap-4 overflow-hidden p-5 md:gap-6 md:p-6"
  >
    <DetailPageShell
      :breadcrumbs="breadcrumbs"
      :title="service?.name || serviceId"
      :description="service?.description || undefined"
    >
      <template #badges>
        <span
          v-if="service"
          class="status-dot-badge inline-flex items-center gap-1.5 px-2.5 py-0.5 rounded-full text-xs font-medium transition-all"
          :class="{
            'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/40 dark:text-emerald-400 border border-emerald-200 dark:border-emerald-800/50':
              service.status === 'PUBLISHED',
            'bg-amber-50 text-amber-700 dark:bg-amber-950/40 dark:text-amber-400 border border-amber-200 dark:border-amber-800/50':
              service.status === 'DISABLED',
            'bg-slate-100 text-slate-700 dark:bg-slate-800 dark:text-slate-300 border border-slate-200 dark:border-slate-700':
              service.status === 'DRAFT',
          }"
        >
          <span
            class="w-1.5 h-1.5 rounded-full"
            :class="{
              'bg-emerald-500 animate-pulse': service.status === 'PUBLISHED',
              'bg-amber-500': service.status === 'DISABLED',
              'bg-slate-400': service.status === 'DRAFT',
            }"
          />
          {{ statusLabel(service.status) }}
        </span>

        <span
          v-if="service?.active_version_number"
          class="text-xs px-2 py-0.5 rounded-md border inline-flex items-center gap-1.5"
          :class="
            diff?.has_changes
              ? 'font-medium text-amber-700 dark:text-amber-400 bg-amber-50 dark:bg-amber-950/35 border-amber-200 dark:border-amber-800/50'
              : 'font-medium text-emerald-700 dark:text-emerald-400 bg-emerald-50 dark:bg-emerald-950/35 border-emerald-200 dark:border-emerald-800/50'
          "
        >
          <span class="font-mono">{{
            t("mcpService.activeVersionState", { version: service.active_version_number })
          }}</span>
          <span v-if="diff" class="text-[11px] opacity-90">
            ·
            {{
              diff.has_changes
                ? t("mcpService.withUnpublishedChanges")
                : t("mcpService.noUnpublishedChanges")
            }}
          </span>
        </span>
      </template>

      <template #meta>
        <span v-if="service?.endpoint_path" class="endpoint-meta">
          {{ t("mcpService.endpointPath") }}:
          <code class="font-mono" :title="service.endpoint_path">{{ service.endpoint_path }}</code>
        </span>
        <span>ID: {{ serviceId }}</span>
      </template>

      <template #actions>
        <el-button
          v-if="service?.status === 'DRAFT'"
          type="primary"
          :icon="Rocket"
          :loading="publishing"
          @click="openPublishDialog"
        >
          {{ t("mcpService.publish") }}
        </el-button>

        <template v-if="service?.status === 'PUBLISHED'">
          <el-popover v-if="diff?.has_changes" placement="bottom-end" :width="300" trigger="hover">
            <template #reference>
              <el-button
                type="primary"
                :icon="Rocket"
                :loading="publishing"
                @click="openPublishDialog"
              >
                {{ t("mcpService.publishChanges") }}
              </el-button>
            </template>
            <DiffSummaryList
              :items="diffSummary"
              :limit="5"
              :title="t('mcpService.hasUnpublishedChanges')"
            />
          </el-popover>
          <el-button
            type="warning"
            plain
            :icon="PowerOff"
            :loading="statusChanging"
            @click="handleDisable"
          >
            {{ t("mcpService.disable") }}
          </el-button>
        </template>

        <template v-if="service?.status === 'DISABLED'">
          <el-button type="success" :icon="Power" :loading="statusChanging" @click="handleEnable">
            {{ t("mcpService.enable") }}
          </el-button>
          <el-button
            v-if="diff?.has_changes"
            type="primary"
            plain
            :icon="Rocket"
            :loading="publishing"
            @click="openPublishDialog"
          >
            {{ t("mcpService.publishChanges") }}
          </el-button>
        </template>
      </template>
    </DetailPageShell>

    <SegmentedTabs v-model="activeTab" :tabs="tabs" class="shrink-0" />

    <div class="detail-page-content min-w-0 flex-1 min-h-0 overflow-y-auto pr-1 pb-2">
      <div v-if="activeTab === 'basic'" class="grid grid-cols-1 lg:grid-cols-2 gap-4 w-full">
        <section class="console-card detail-page-section justify-between">
          <el-form label-position="top" class="detail-form flex flex-col gap-4">
            <el-form-item :label="t('mcpService.serviceCodeWithFormat')" class="!mb-0">
              <ListCellText :value="service?.code" mono class="select-all" />
            </el-form-item>

            <el-form-item :label="t('mcpService.serviceId')" class="!mb-0">
              <ListCellText :value="service?.id" mono class="select-all" />
            </el-form-item>

            <el-form-item :label="t('common.name')" required class="!mb-0">
              <el-input
                v-model="formData.name"
                :placeholder="t('common.placeholder.name')"
                maxlength="64"
                show-word-limit
              />
            </el-form-item>
            <el-form-item :label="t('common.description')" class="!mb-0">
              <el-input
                v-model="formData.description"
                type="textarea"
                :rows="5"
                maxlength="500"
                show-word-limit
                :placeholder="t('common.placeholder.description')"
              />
            </el-form-item>
          </el-form>

          <div
            class="mt-4 pt-4 border-t border-[var(--ep-border-color-lighter)] flex items-center justify-between"
          >
            <el-button type="primary" :loading="saving" :disabled="!isDirty" @click="handleSave">
              {{ t("common.save") }}
            </el-button>

            <div class="flex items-center gap-3 text-xs text-[var(--ep-text-color-secondary)]">
              <span
                v-if="isDirty"
                class="text-[var(--ep-color-warning)] font-medium flex items-center gap-1"
              >
                <el-icon><InfoFilled /></el-icon> {{ t("common.unsavedChanges") }}
              </span>
              <span>{{
                t("common.lastModifiedAt", {
                  time: service?.updated_at ? formatDateTime(service.updated_at) : "-",
                })
              }}</span>
            </div>
          </div>
        </section>

        <McpAccessConfigCard :service="service" class="detail-page-section" />
      </div>

      <div v-else :class="{ 'scope-panel': activeTab === 'playground' }">
        <RouterView v-slot="{ Component }">
          <component
            :is="Component"
            :service-id="serviceId"
            :service="service"
            @refresh="refreshAll"
          />
        </RouterView>
      </div>
    </div>

    <el-dialog
      v-model="publishDialogVisible"
      :title="
        service?.status === 'PUBLISHED'
          ? t('mcpService.publishChangesConfirmTitle')
          : t('mcpService.publishConfirmTitle')
      "
      width="520px"
      append-to-body
    >
      <div class="flex flex-col gap-4">
        <p class="text-sm text-[var(--ep-text-color-regular)] m-0">
          {{
            service?.status === "PUBLISHED"
              ? t("mcpService.publishChangesConfirmDesc")
              : service?.status === "DISABLED"
                ? t("mcpService.publishDisabledConfirmDesc")
                : t("mcpService.publishConfirmDesc")
          }}
        </p>

        <PublishHealthCheck
          v-if="publishDialogVisible"
          :service-id="serviceId"
          @navigate="handleHealthNavigate"
        />

        <div
          v-if="diffSummary.length"
          class="rounded-lg p-3 bg-[var(--ep-fill-color-lighter)] border border-[var(--ep-border-color-lighter)] flex flex-col gap-2"
        >
          <div
            class="text-xs font-semibold text-[var(--ep-text-color-primary)] mb-0.5 border-b border-[var(--ep-border-color-lighter)] pb-1.5"
          >
            {{ t("mcpService.publishSummaryTitle") }}
          </div>
          <DiffSummaryList :items="diffSummary" />
        </div>

        <el-form label-position="top">
          <el-form-item :label="t('mcpService.releaseNote')">
            <el-input
              v-model="releaseNote"
              type="textarea"
              :rows="3"
              maxlength="200"
              show-word-limit
              :placeholder="t('mcpService.releaseNotePlaceholder')"
            />
          </el-form-item>
        </el-form>
      </div>

      <template #footer>
        <div class="dialog-footer flex justify-end gap-3">
          <el-button @click="publishDialogVisible = false">{{ t("common.cancel") }}</el-button>
          <el-button type="primary" :loading="publishing" @click="confirmPublish">
            {{ t("mcpService.confirmPublish") }}
          </el-button>
        </div>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.mcp-detail-page {
  width: min(var(--xiaoai-page-max), 100%);
  margin: 0 auto;
}

.endpoint-meta {
  min-width: 0;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

@media (width < 768px) {
  .scope-panel {
    padding: 20px;
    border: 1px solid var(--xiaoai-surface-border);
    border-radius: var(--xiaoai-surface-radius);
    background: var(--ep-bg-color);
  }
}

.panel-heading h2 {
  margin: 0;
  color: var(--ep-text-color-primary);
  font-size: 16px;
  font-weight: 650;
}

.panel-heading span {
  color: var(--ep-text-color-secondary);
  font-size: 12px;
}

.detail-actions :deep(.el-button .el-icon svg) {
  width: 16px;
  height: 16px;
}
</style>
