<route lang="yaml">
meta:
  activeMenu: /mcp-services
  admin: true
</route>

<script setup lang="ts">
import { Skeleton } from "~/components/ui/skeleton";
import { Button } from "~/components/ui/button";
import { LoaderCircle, Power, PowerOff } from "@lucide/vue";
import { computed, nextTick, onBeforeUnmount, onMounted, ref, useTemplateRef, watch } from "vue";
import { useRoute } from "vue-router";
import { toast } from "vue-sonner";
import { confirm } from "~/composables/confirm";
import { useI18n } from "vue-i18n";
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
import { mcpPromptKeys, subjectKeys, workbenchKeys } from "~/api/query-keys";
import McpOverviewGuide from "~/components/mcp-service/McpOverviewGuide.vue";
import McpRuntimeOverview from "~/components/mcp-service/McpRuntimeOverview.vue";
import {
  mcpOverviewGuide,
  type McpOverviewRead,
} from "~/components/mcp-service/mcp-overview-destinations";
import { useDetailTabs } from "~/composables/useWorkspaceRoute";
import { assistantWorkspaceChange } from "~/composables/useAssistantDock";
import { useRecordVisit } from "~/composables/useRecentVisits";
import { useAuthStore } from "~/stores/auth";
import type { SectionNavItem } from "~/components/common/SectionNav.vue";
import WorkspaceShell from "~/components/common/WorkspaceShell.vue";
import type { StatusTone } from "~/components/common/StatusBadge.vue";

import { mcpDirectoryLocation } from "~/utils/mcp-directory";

const { t } = useI18n();
const route = useRoute("/mcp-services/[id]");
const auth = useAuthStore();

const serviceId = route.params.id;
const serviceEditable = computed(() => auth.isAdmin);
const serviceRead = ref<"loading" | "loaded" | "failed" | "inaccessible">("loading");
let serviceReadController: AbortController | undefined;
const service = ref<McpServiceVO | null>(null);
// The call audit is readable by administrators only.
const canReadAudit = computed(() => auth.isAdmin);
useRecordVisit("mcp-service", serviceId, () => service.value?.name);
const overviewRead = computed<McpOverviewRead>(() => {
  if (serviceRead.value === "loading") return "loading";
  return serviceRead.value === "loaded" && service.value ? "ready" : "failed";
});
const diff = ref<McpServiceDiffVO | null>(null);
/** The last diff request failed; the release tab shows that instead of waiting. */
const diffFailed = ref(false);
const statusChanging = ref(false);
/** A confirmed live release shows its runtime; other states keep the next-step guide. */
const showRuntime = computed(
  () =>
    mcpOverviewGuide({
      read: overviewRead.value,
      status: service.value?.status,
      hasEndpoint: Boolean(service.value?.endpoint_path?.trim()),
    }).note === "published",
);

const { tab: segment, section } = useDetailTabs("/mcp-services", { indexTab: "overview" });

const sections = computed<SectionNavItem[]>(() => [
  section("overview", t("mcpService.tab.overview")),
  section("connect", t("mcpService.tab.connect")),
  section("access", t("mcpService.tab.accessControl")),
  section("basic", t("mcpService.tab.basic")),
  section("scope", t("mcpService.tab.dataScope")),
  section("tools", t("mcpService.tab.tools")),
  section("prompts", t("mcpService.tab.prompts")),
  section("playground", t("mcpService.tab.playground")),
  section("version", t("mcpService.tab.version")),
  section("stats", t("mcpService.tab.usageStats")),
  section("qa-logs", t("mcpService.tab.qaLogs")),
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

const workspace = useTemplateRef<InstanceType<typeof WorkspaceShell>>("workspace");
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
  await Promise.all([loadService(), loadDiff()]);
};

async function retryDetail() {
  workspace.value?.focusHeading();
  await refreshAll();
}

const queryClient = useQueryClient();
// Edits, releases, rollbacks and status changes alter what the workbench and subject
// release-impact tabs list for this service: its status, live version and draft. Prompt
// activation and deletion refresh the prompt directory mounted by its own section.
const afterChange = () => {
  void queryClient.invalidateQueries({ queryKey: subjectKeys.all });
  void queryClient.invalidateQueries({ queryKey: workbenchKeys.all });
  void queryClient.invalidateQueries({ queryKey: mcpPromptKeys.list(serviceId) });
  return refreshAll();
};

const handleDisable = async () => {
  if (!serviceEditable.value || statusChanging.value) return;
  const accepted = await confirm({
    title: t("mcpService.disableConfirmTitle"),
    description: t("mcpService.disableConfirmMsg"),
    tone: "danger",
  });
  if (!accepted || !serviceEditable.value || statusChanging.value) return;
  statusChanging.value = true;
  try {
    await disableMcpService(serviceId);
    toast.success(t("mcpService.disableSuccess"));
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
    toast.success(t("mcpService.enableSuccess"));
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
onMounted(refreshAll);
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
  <WorkspaceShell ref="workspace" :ready="Boolean(service)" content-class="detail-page-content">
    <template #header>
      <DetailPageShell
        :breadcrumbs="breadcrumbs"
        :title="service?.name || serviceId"
        focusable-title
      >
        <template #badges>
          <StatusBadge v-if="service" :tone="statusTone(service.status)">
            {{ statusLabel(service.status) }}
          </StatusBadge>
        </template>
      </DetailPageShell>
      <div
        v-if="service && serviceRead === 'failed' && segment !== 'connect'"
        role="alert"
        class="flex flex-wrap items-center gap-2 text-sm text-destructive"
      >
        {{ t("mcpService.configuration.refreshFailed") }}
        <Button type="button" variant="outline" size="sm" @click="loadService">
          {{ t("mcpService.accessConfig.retryDetails") }}
        </Button>
      </div>
    </template>
    <template #state>
      <WorkSurface
        v-if="serviceRead === 'loading'"
        as="div"
        role="status"
        :aria-label="t('mcpService.accessConfig.loadingDetails')"
      >
        <Skeleton class="h-4 w-32 motion-reduce:animate-none" aria-hidden="true" />
        <Skeleton class="h-4 w-2/3 max-w-72 motion-reduce:animate-none" aria-hidden="true" />
      </WorkSurface>
      <WorkSurface v-else as="div">
        <CollectionFeedback
          kind="error"
          announce
          :title="t('mcpService.accessConfig.loadFailed')"
          :description="
            t(
              serviceRead === 'inaccessible'
                ? 'mcpService.accessConfig.inaccessible'
                : 'mcpService.configuration.retryDescription',
            )
          "
        >
          <Button
            v-if="serviceRead === 'failed'"
            type="button"
            variant="outline"
            @click="retryDetail"
          >
            {{ t("mcpService.accessConfig.retryDetails") }}
          </Button>
          <Button v-else as-child variant="outline">
            <RouterLink :to="directoryLocation">
              {{ t("mcpService.accessConfig.backToServices") }}
            </RouterLink>
          </Button>
        </CollectionFeedback>
      </WorkSurface>
    </template>
    <template #navigation>
      <SectionNav :items="sections" :active="segment" :label="t('mcpService.sectionsLabel')" />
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

    <div
      v-else
      :class="{ 'playground-panel': segment === 'playground' }"
      data-section-workspace-view
    >
      <RouterView v-slot="{ Component }">
        <component
          :is="Component"
          :key="assistantRevision"
          :service-id="serviceId"
          :service="service"
          :diff="diff"
          :diff-failed="diffFailed"
          :can-read-audit="canReadAudit"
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
                <Button
                  v-if="service.status === 'PUBLISHED'"
                  type="button"
                  variant="outline"
                  class="text-destructive hover:text-destructive"
                  :disabled="statusChanging"
                  @click="handleDisable"
                  ><LoaderCircle
                    v-if="statusChanging"
                    class="animate-spin motion-reduce:animate-none"
                    aria-hidden="true"
                  /><PowerOff v-else aria-hidden="true" />
                  {{ t("mcpService.disable") }}
                </Button>
                <Button
                  v-else-if="service.status === 'DISABLED'"
                  type="button"
                  variant="outline"
                  :disabled="statusChanging"
                  @click="handleEnable"
                  ><LoaderCircle
                    v-if="statusChanging"
                    class="animate-spin motion-reduce:animate-none"
                    aria-hidden="true"
                  /><Power v-else aria-hidden="true" />
                  {{ t("mcpService.enable") }}
                </Button>
              </template>
              <StatusBadge :tone="statusTone(service.status)">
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
.playground-panel {
  block-size: 100%;
  min-block-size: 360px;
}
</style>
