<route lang="yaml">
meta:
  activeMenu: /mcp-services
</route>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from "vue";
import { useRoute } from "vue-router";
import { ElMessage, ElMessageBox } from "element-plus";
import { useI18n } from "vue-i18n";
import { Power, PowerOff } from "@lucide/vue";
import { useQueryClient } from "@tanstack/vue-query";
import { useEventBus } from "@vueuse/core";
import type { McpServiceDiffVO, McpServiceVO } from "~/api/mcp-service";
import {
  disableMcpService,
  enableMcpService,
  getMcpService,
  getMcpServiceDiff,
} from "~/api/mcp-service";
import { normalizeError, notifyError } from "~/api/http";
import { subjectKeys, workbenchKeys } from "~/api/query-keys";
import { resolveToolDraftAccess } from "~/components/mcp-service/tool-draft-access";
import { serviceVersionText } from "~/components/mcp-service/serviceVersion";
import McpOverviewGuide from "~/components/mcp-service/McpOverviewGuide.vue";
import McpRuntimeOverview from "~/components/mcp-service/McpRuntimeOverview.vue";
import {
  mcpOverviewGuide,
  type McpOverviewRead,
} from "~/components/mcp-service/mcp-overview-destinations";
import { useDetailTabs } from "~/composables/useWorkspaceRoute";
import { assistantWorkspaceChange } from "~/composables/useAssistantDock";
import { useMcpServiceEditAccess } from "~/composables/useMcpServiceEditAccess";
import { useMcpPrompts } from "~/composables/useMcpPrompts";
import { useRecordVisit } from "~/composables/useRecentVisits";
import { countDraftChanges } from "~/composables/useSubjectWorkbench";
import { assistantAccess } from "~/api/assistantChat";
import { useAuthStore } from "~/stores/auth";
import type { HeaderFact } from "~/components/common/HeaderFacts.vue";
import type { SectionNavGroup } from "~/components/common/SectionNav.vue";
import WorkspaceShell from "~/components/common/WorkspaceShell.vue";
import type { StatusTone } from "~/components/common/StatusBadge.vue";

import { mcpDirectoryLocation } from "~/utils/mcp-directory";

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
const { query: editAccessQuery, editable: serviceEditable } = useMcpServiceEditAccess(serviceId);
const toolDraftAccess = computed(() =>
  resolveToolDraftAccess(
    editAccessQuery.data.value,
    editAccessQuery.isFetching.value,
    editAccessQuery.isError.value,
  ),
);
const serviceRead = ref<"loading" | "loaded" | "failed" | "inaccessible">("loading");
let serviceReadController: AbortController | undefined;
const service = ref<McpServiceVO | null>(null);
useRecordVisit("mcp-service", serviceId, () => service.value?.name);
const overviewRead = computed<McpOverviewRead>(() => {
  if (serviceRead.value === "loading") return "loading";
  return serviceRead.value === "loaded" && service.value ? "ready" : "failed";
});
const diff = ref<McpServiceDiffVO | null>(null);
/** The last diff request failed; the release tab shows that instead of waiting. */
const diffFailed = ref(false);
const statusChanging = ref(false);
const promptQuery = useMcpPrompts(serviceId);
const promptCount = computed(() =>
  promptQuery.isSuccess.value ? promptQuery.data.value?.length : undefined,
);
/** A confirmed live release shows its runtime; other states keep the next-step guide. */
const showRuntime = computed(
  () =>
    mcpOverviewGuide({
      read: overviewRead.value,
      status: service.value?.status,
      activeVersion: service.value?.active_version_number,
      hasEndpoint: Boolean(service.value?.endpoint_path?.trim()),
    }).note === "published",
);

const { tab: segment, section } = useDetailTabs("/mcp-services", { indexTab: "overview" });

const sections = computed<SectionNavGroup[]>(() => [
  { key: "overview", items: [section("overview", t("mcpService.tab.overview"))] },
  {
    key: "access",
    label: t("mcpService.groups.access"),
    items: [
      section("connect", t("mcpService.tab.connect")),
      // The key and the access policy are readable with EDIT permission only; the links stay
      // while that permission is rechecked, and the pages show their own permission state.
      ...(editAccessQuery.data.value === true
        ? [
            section("key", t("mcpService.tab.serviceKey")),
            section("access", t("mcpService.tab.accessControl")),
          ]
        : []),
    ],
  },
  {
    key: "config",
    label: t("mcpService.tab.config"),
    items: [
      section("basic", t("mcpService.tab.basic")),
      section("scope", t("mcpService.tab.dataScope")),
      section("tools", t("mcpService.tab.tools"), service.value?.tool_count ?? 0),
      section("prompts", t("mcpService.tab.prompts"), promptCount.value),
    ],
  },
  {
    key: "release",
    label: t("mcpService.groups.release"),
    items: [
      section("playground", t("mcpService.tab.playground")),
      section("version", t("mcpService.tab.version")),
      section("stats", t("mcpService.tab.usageStats")),
      section("qa-logs", t("mcpService.tab.qaLogs")),
      ...(canReadAudit.value ? [section("audit", t("mcpService.tab.audit"))] : []),
    ],
  },
]);

const directoryLocation = computed(() => mcpDirectoryLocation(route.query));
const breadcrumbs = computed(() => [
  {
    label: t("mcpService.title"),
    to: directoryLocation.value,
  },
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
  serviceVersionText(t, service.value?.status, service.value?.active_version_number),
);

const draftText = computed(() => {
  if (diffFailed.value) return t("common.loadFailed");
  if (!diff.value) return "–";
  if (!service.value?.active_version_number) return t("mcpService.release.firstRelease");
  return diff.value.has_changes
    ? t("mcpService.draftCount", { count: countDraftChanges(diff.value) })
    : t("mcpService.noDraftChanges");
});

const headerFacts = computed<HeaderFact[]>(() => [
  { key: "version", label: t("mcpService.facts.activeVersion"), value: versionText.value },
  { key: "draft", label: t("mcpService.facts.draft"), value: draftText.value },
]);
const availabilityId = "service-availability";

const loadService = async () => {
  serviceReadController?.abort();
  const controller = new AbortController();
  serviceReadController = controller;
  serviceRead.value = "loading";
  try {
    const detail = await getMcpService(serviceId, controller.signal);
    if (controller.signal.aborted) return;
    service.value = detail;
    serviceRead.value = "loaded";
  } catch (error) {
    if (controller.signal.aborted) return;
    const { status } = normalizeError(error);
    if (status === 401 || status === 403 || status === 404) {
      service.value = null;
      serviceRead.value = "inaccessible";
    } else {
      serviceRead.value = "failed";
    }
  }
};

const loadDiff = async () => {
  diffFailed.value = false;
  try {
    diff.value = await getMcpServiceDiff(serviceId);
  } catch {
    // The header's draft fact and the release tab show the failure, so no toast is added.
    diffFailed.value = true;
  }
};

const refreshAll = async () => {
  await Promise.all([loadService(), loadDiff(), promptQuery.refetch()]);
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
  if (!serviceEditable.value || statusChanging.value) return;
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
  if (!serviceEditable.value || statusChanging.value) return;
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
  if (!serviceEditable.value || statusChanging.value) return;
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

watch(
  () => [segment.value, route.hash, serviceRead.value],
  async () => {
    if (
      segment.value !== "basic" ||
      route.hash !== "#" + availabilityId ||
      serviceRead.value !== "loaded"
    )
      return;
    await nextTick();
    document.getElementById(availabilityId)?.focus();
  },
  { immediate: true, flush: "post" },
);
onMounted(() => Promise.all([loadService(), loadDiff()]));
// The platform assistant can change this service's scope, tools and status; the open tab reloads
// by remounting, since scope and tool tabs keep their own copy of the draft.
const assistantRevision = ref(0);
useEventBus(assistantWorkspaceChange).on(() => {
  assistantRevision.value += 1;
  void afterChange();
});
onBeforeUnmount(() => serviceReadController?.abort());
</script>

<template>
  <WorkspaceShell content-class="detail-page-content pb-2">
    <template #header>
      <DetailPageShell :breadcrumbs="breadcrumbs" :title="service?.name || serviceId">
        <template #badges>
          <StatusBadge v-if="service" :tone="statusTone(service.status)" dot>
            {{ statusLabel(service.status) }}
          </StatusBadge>
        </template>

        <template v-if="service" #meta>
          <HeaderFacts :items="headerFacts" />
        </template>
      </DetailPageShell>
    </template>
    <template #navigation>
      <SectionNav
        :groups="sections"
        :active="segment"
        :label="t('mcpService.sectionsLabel')"
        grouped
      />
    </template>
    <div v-if="segment === 'overview'" class="mcp-overview">
      <p
        v-if="service?.description"
        class="m-0 max-w-[72em] text-body leading-[1.55] text-[var(--ink-secondary)] [overflow-wrap:anywhere]"
      >
        {{ service.description }}
      </p>
      <McpRuntimeOverview
        v-if="showRuntime"
        :service-id="serviceId"
        :editable="serviceEditable"
        :query="route.query"
      />
      <McpOverviewGuide
        v-else
        :service-id="serviceId"
        :service="service"
        :read="overviewRead"
        :diff-failed="diffFailed"
        :query="route.query"
      />
    </div>

    <div v-else :class="{ 'scope-panel': segment === 'playground' }" data-section-workspace-view>
      <RouterView v-slot="{ Component }">
        <component
          :is="Component"
          :key="assistantRevision"
          :service-id="serviceId"
          :service="service"
          :diff="diff"
          :diff-failed="diffFailed"
          :draft-access="toolDraftAccess"
          v-bind="segment === 'basic' || segment === 'connect' ? { serviceRead } : {}"
          @refresh="afterChange"
          @retry="loadService"
        >
          <template v-if="segment === 'basic' && service" #availability>
            <PageSection
              :id="availabilityId"
              tabindex="-1"
              :title="t('mcpService.configuration.availability')"
              :description="
                t(
                  service.status === 'DISABLED'
                    ? 'mcpService.configuration.resumeDescription'
                    : service.status === 'PUBLISHED'
                      ? 'mcpService.configuration.availabilityDescription'
                      : 'mcpService.configuration.draftDescription',
                )
              "
            >
              <template
                v-if="serviceEditable && (serviceRead === 'loaded' || statusChanging)"
                #actions
              >
                <el-button
                  v-if="service.status === 'PUBLISHED'"
                  round
                  plain
                  type="danger"
                  :icon="PowerOff"
                  :loading="statusChanging"
                  @click="handleDisable"
                >
                  {{ t("mcpService.disable") }}
                </el-button>
                <el-button
                  v-else-if="service.status === 'DISABLED'"
                  round
                  :icon="Power"
                  :loading="statusChanging"
                  @click="handleEnable"
                >
                  {{ t("mcpService.enable") }}
                </el-button>
              </template>
              <StatusBadge :tone="statusTone(service.status)" dot>
                {{ statusLabel(service.status) }}
              </StatusBadge>
            </PageSection>
          </template>
        </component>
      </RouterView>
    </div>
  </WorkspaceShell>
</template>

<style scoped>
.mcp-overview {
  display: grid;
  gap: 24px;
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
