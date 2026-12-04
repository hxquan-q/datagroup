<route lang="yaml">
meta:
  activeMenu: /mcp-services
</route>

<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import { useRoute } from "vue-router";
import { ElMessage, ElMessageBox } from "element-plus";
import { useI18n } from "vue-i18n";
import { ChevronRight, Power, PowerOff } from "@lucide/vue";
import { useQueryClient } from "@tanstack/vue-query";
import type { McpServiceDiffVO, McpServiceVO } from "~/api/mcp-service";
import {
  disableMcpService,
  enableMcpService,
  getMcpService,
  getMcpServiceDiff,
} from "~/api/mcp-service";
import { notifyError } from "~/api/http";
import { listPrompts } from "~/api/mcp-prompt";
import { subjectKeys, workbenchKeys } from "~/api/query-keys";
import McpAccessConfigCard from "~/components/mcp-service/McpAccessConfigCard.vue";
import { useDetailTabs, workspaceListLocation } from "~/composables/useWorkspaceRoute";
import { useRecordVisit } from "~/composables/useRecentVisits";
import { countDraftChanges } from "~/composables/useSubjectWorkbench";
import { formatDateTime } from "~/composables/datetime";
import { assistantAccess } from "~/api/assistantChat";
import { useAuthStore } from "~/stores/auth";
import type { HeaderFact } from "~/components/common/HeaderFacts.vue";
import type { InfoListItem } from "~/components/common/InfoList.vue";
import type { StatusTone } from "~/components/common/StatusBadge.vue";

const CONFIG_TABS = ["basic", "scope", "tools", "prompts"];

const { t } = useI18n();
const route = useRoute("/mcp-services/[id]");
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
const service = ref<McpServiceVO | null>(null);
useRecordVisit("mcp-service", serviceId, () => service.value?.name);
const diff = ref<McpServiceDiffVO | null>(null);
/** The last diff request failed; the release tab shows that instead of waiting. */
const diffFailed = ref(false);
const statusChanging = ref(false);
const promptCount = ref(0);

const segment = useDetailTabs("/mcp-services", { indexTab: "overview" });
const activeTab = computed({
  get: () => (CONFIG_TABS.includes(segment.value) ? "config" : segment.value),
  set: (value: string) => {
    segment.value = value === "config" ? "basic" : value;
  },
});

const tabs = computed(() => [
  { key: "overview", label: t("mcpService.tab.overview") },
  { key: "config", label: t("mcpService.tab.config") },
  { key: "playground", label: t("mcpService.tab.playground") },
  { key: "version", label: t("mcpService.tab.version") },
  { key: "stats", label: t("mcpService.tab.usageStats") },
  ...(canReadAudit.value ? [{ key: "audit", label: t("mcpService.tab.audit") }] : []),
]);

const configTabs = computed(() => [
  { key: "basic", label: t("mcpService.tab.basic") },
  { key: "scope", label: t("mcpService.tab.dataScope") },
  { key: "tools", label: t("mcpService.tab.tools"), badge: service.value?.tool_count ?? 0 },
  { key: "prompts", label: t("mcpService.tab.prompts"), badge: promptCount.value },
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

const statusTone = (status?: string): StatusTone => {
  if (status === "PUBLISHED") return "success";
  if (status === "DISABLED") return "warning";
  return "neutral";
};

const versionText = computed(() =>
  service.value?.active_version_number
    ? `v${service.value.active_version_number}`
    : t("mcpService.notPublished"),
);

const draftText = computed(() => {
  if (!diff.value) return "–";
  if (!service.value?.active_version_number) return t("mcpService.release.firstRelease");
  return diff.value.has_changes
    ? t("mcpService.draftCount", { count: countDraftChanges(diff.value) })
    : t("mcpService.noDraftChanges");
});

const headerFacts = computed<HeaderFact[]>(() => [
  { key: "version", label: t("mcpService.facts.activeVersion"), value: versionText.value },
  { key: "draft", label: t("mcpService.facts.draft"), value: draftText.value },
  {
    key: "endpoint",
    label: t("mcpService.facts.endpoint"),
    value: service.value?.endpoint_path ? `POST ${service.value.endpoint_path}` : "–",
    mono: true,
  },
]);

const overviewFacts = computed<InfoListItem[]>(() => [
  {
    key: "code",
    label: t("mcpService.serviceCodeWithFormat"),
    value: service.value?.code,
    mono: true,
    copyable: true,
  },
  {
    key: "id",
    label: t("mcpService.serviceId"),
    value: service.value?.id,
    mono: true,
    copyable: true,
  },
  { key: "status", label: t("mcpService.status.label") },
  { key: "version", label: t("mcpService.facts.activeVersion"), value: versionText.value },
  { key: "draft", label: t("mcpService.overview.draftChanges") },
  { key: "tools", label: t("mcpService.toolCount"), value: service.value?.tool_count ?? 0 },
  { key: "prompts", label: t("mcpService.overview.promptCount"), value: promptCount.value },
  {
    key: "updated",
    label: t("mcpService.overview.updatedAt"),
    value: service.value?.updated_at ? formatDateTime(service.value.updated_at) : null,
  },
]);

const versionPath = computed(() => `/mcp-services/${encodeURIComponent(serviceId)}/version`);

const loadService = async () => {
  try {
    loading.value = true;
    service.value = await getMcpService(serviceId);
  } catch (error) {
    notifyError(error, t("common.loadFailed"));
  } finally {
    loading.value = false;
  }
};

const loadDiff = async () => {
  diffFailed.value = false;
  try {
    diff.value = await getMcpServiceDiff(serviceId);
  } catch (error) {
    diffFailed.value = true;
    notifyError(error, t("common.loadFailed"));
  }
};

const loadPrompts = async () => {
  try {
    promptCount.value = (await listPrompts(serviceId)).length;
  } catch (error) {
    notifyError(error, t("common.loadFailed"));
  }
};

const refreshAll = async () => {
  await Promise.all([loadService(), loadDiff(), loadPrompts()]);
};

const queryClient = useQueryClient();
// Edits, releases, rollbacks and status changes alter what the workbench and subject
// release-impact tabs list for this service: its status, live version and draft.
const afterChange = () => {
  void queryClient.invalidateQueries({ queryKey: subjectKeys.all });
  void queryClient.invalidateQueries({ queryKey: workbenchKeys.all });
  return refreshAll();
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
  } catch {
    return;
  }
  statusChanging.value = true;
  try {
    await disableMcpService(serviceId);
    ElMessage.success(t("mcpService.disableSuccess"));
    await afterChange();
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    statusChanging.value = false;
  }
};

const handleEnable = async () => {
  statusChanging.value = true;
  try {
    await enableMcpService(serviceId);
    ElMessage.success(t("mcpService.enableSuccess"));
    await afterChange();
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    statusChanging.value = false;
  }
};

onMounted(refreshAll);
</script>

<template>
  <div
    v-loading="loading && !service"
    class="mcp-detail-page flex min-h-0 flex-1 flex-col gap-4 overflow-hidden p-5 md:gap-6 md:p-6"
  >
    <DetailPageShell
      :breadcrumbs="breadcrumbs"
      :title="service?.name || serviceId"
      :description="service?.description || undefined"
    >
      <template #badges>
        <StatusBadge v-if="service" :tone="statusTone(service.status)" dot>
          {{ statusLabel(service.status) }}
        </StatusBadge>
      </template>

      <template v-if="service" #meta>
        <HeaderFacts :items="headerFacts" />
      </template>

      <template #actions>
        <el-button
          v-if="service?.status === 'PUBLISHED'"
          round
          :icon="PowerOff"
          :loading="statusChanging"
          @click="handleDisable"
        >
          {{ t("mcpService.disable") }}
        </el-button>
        <el-button
          v-else-if="service?.status === 'DISABLED'"
          round
          :icon="Power"
          :loading="statusChanging"
          @click="handleEnable"
        >
          {{ t("mcpService.enable") }}
        </el-button>
      </template>
    </DetailPageShell>

    <SegmentedTabs v-model="activeTab" :tabs="tabs" variant="page" class="shrink-0" />

    <div class="detail-page-content min-w-0 flex-1 min-h-0 overflow-y-auto pb-2">
      <div v-if="activeTab === 'overview'" class="overview-grid">
        <section class="work-surface">
          <PageSection :title="t('mcpService.serviceInfo')">
            <InfoList :items="overviewFacts">
              <template #status>
                <StatusBadge v-if="service" :tone="statusTone(service.status)" dot>
                  {{ statusLabel(service.status) }}
                </StatusBadge>
              </template>
              <template #draft>
                <RouterLink :to="versionPath" class="overview-link">
                  {{ draftText }}
                  <ChevronRight :size="15" :stroke-width="1.75" aria-hidden="true" />
                </RouterLink>
              </template>
            </InfoList>
          </PageSection>
        </section>
        <section class="work-surface">
          <McpAccessConfigCard :service="service" />
        </section>
      </div>

      <div v-else class="flex flex-col gap-4">
        <SegmentedTabs
          v-if="activeTab === 'config'"
          v-model="segment"
          :tabs="configTabs"
          class="config-switch"
        />
        <div :class="{ 'scope-panel': activeTab === 'playground' }">
          <RouterView v-slot="{ Component }">
            <component
              :is="Component"
              :service-id="serviceId"
              :service="service"
              :diff="diff"
              :diff-failed="diffFailed"
              @refresh="afterChange"
            />
          </RouterView>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.mcp-detail-page {
  width: min(var(--xiaoai-page-max), 100%);
  margin: 0 auto;
}

.overview-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
  align-items: start;
  gap: 24px;
}

.overview-link {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  color: var(--brand-link);
  text-decoration: none;
}

.overview-link:hover {
  text-decoration: underline;
}

.config-switch {
  align-self: flex-start;
  width: auto;
}

@media (width < 1024px) {
  .overview-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}

@media (width < 768px) {
  .scope-panel {
    padding: 20px;
    border: 1px solid var(--xiaoai-surface-border);
    border-radius: var(--xiaoai-surface-radius);
    background: var(--ep-bg-color);
  }
}
</style>
