<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import { useRoute } from "vue-router";
import type { McpServiceVO } from "~/api/mcp-service";
import type { ToolsResponse } from "~/api/mcp-tool";
import { listTools } from "~/api/mcp-tool";
import { normalizeError } from "~/api/http";
import { Button } from "~/components/ui/button";
import { Skeleton } from "~/components/ui/skeleton";
import { useDetailTabs, useQueryField } from "~/composables/useWorkspaceRoute";
import PrebuiltToolList from "./PrebuiltToolList.vue";
import CustomToolList from "./CustomToolList.vue";
import McpToolDiscoveryGuide from "./McpToolDiscoveryGuide.vue";
import type { ToolDraftAccess } from "./tool-draft-access";
import { MCP_TOOL_DISCOVERY_ANCHOR, toolGuideConnectionLocation } from "./mcp-tool-discovery-route";
import { serviceVersionText } from "./serviceVersion";

const { t } = useI18n();
const route = useRoute();
const props = defineProps<{
  serviceId: string;
  service: McpServiceVO | null;
  draftAccess: ToolDraftAccess;
}>();
const emit = defineEmits<{ refresh: [] }>();

const state = ref<"loading" | "loaded" | "failed" | "inaccessible">("loading");
const tools = ref<ToolsResponse>();
const panel = ref<HTMLElement>();
const editable = computed(() => props.draftAccess === "edit");
const accessNotice = computed(() => {
  switch (props.draftAccess) {
    case "checking":
      return t("mcpService.tool.actions.checking");
    case "view":
      return t("mcpService.tool.actions.readOnly");
    case "unconfirmed":
      return t("mcpService.tool.actions.unconfirmed");
    default:
      return "";
  }
});
let controller: AbortController | undefined;

// The route owns the mode and the custom tool's filter independently of request state.
const kind = useQueryField("kind");
const discovery = useQueryField("tool_guide");
const discoveryOpen = computed({
  get: () => discovery.value === "1",
  set: (visible: boolean) => {
    discovery.value = visible ? "1" : "";
  },
});
const { section } = useDetailTabs("/mcp-services", { indexTab: "overview" });
const activeSubTab = computed({
  get: () => (kind.value === "custom" ? "custom" : "prebuilt"),
  set: (value: string) => {
    kind.value = value === "custom" ? "custom" : "";
  },
});

const subTabs = computed(() => [
  {
    key: "prebuilt",
    label: t("mcpService.tool.prebuiltTitle"),
    badge: state.value === "loaded" ? tools.value?.prebuilt.length : undefined,
  },
  {
    key: "custom",
    label: t("mcpService.tool.customTitle"),
    badge: state.value === "loaded" ? tools.value?.custom.length : undefined,
  },
]);

const liveVersion = computed(() => {
  const version = props.service?.active_version_number;
  return props.service?.status === "PUBLISHED" &&
    typeof version === "number" &&
    Number.isSafeInteger(version) &&
    version > 0
    ? version
    : null;
});

const liveStatus = computed(() => {
  if (props.service?.status === "DRAFT") return t("mcpService.tool.catalog.notPublished");
  if (props.service?.status === "DISABLED") {
    return serviceVersionText(t, "DISABLED", props.service.active_version_number);
  }
  if (liveVersion.value !== null) {
    return t("mcpService.tool.catalog.liveVersion", { version: liveVersion.value });
  }
  return t("mcpService.tool.catalog.liveUnknown");
});

async function loadTools() {
  controller?.abort();
  const request = new AbortController();
  controller = request;
  state.value = "loading";
  try {
    const response = await listTools(props.serviceId, request.signal);
    if (request.signal.aborted) return;
    if (!Array.isArray(response?.prebuilt) || !Array.isArray(response?.custom)) {
      state.value = "failed";
      return;
    }
    tools.value = response;
    state.value = "loaded";
  } catch (error) {
    if (request.signal.aborted) return;
    const { status } = normalizeError(error);
    state.value = status === 403 || status === 404 ? "inaccessible" : "failed";
  }
}

function retry() {
  panel.value?.focus({ preventScroll: true });
  void loadTools();
}

const handleListRefresh = async () => {
  await loadTools();
  emit("refresh");
};

defineExpose({ loadTools });
watch(() => props.serviceId, loadTools, { immediate: true });
onBeforeUnmount(() => controller?.abort());
</script>

<template>
  <PageSection :title="t('mcpService.tool.catalog.title')" class="tool-catalog">
    <template #actions>
      <StatusBadge variant="tag">{{ t("mcpService.tool.catalog.draft") }}</StatusBadge>
      <StatusBadge variant="tag">{{ liveStatus }}</StatusBadge>
    </template>
    <div class="tool-catalog-context">
      <div class="tool-catalog-help">
        <p>{{ t("mcpService.tool.catalog.draftNotice") }}</p>
        <RouterLink class="surface-link" :to="section('scope', t('mcpService.tab.dataScope')).to">
          {{ t("mcpService.tool.catalog.viewScope") }}
        </RouterLink>
      </div>
      <McpToolDiscoveryGuide
        v-if="liveVersion !== null"
        v-model:open="discoveryOpen"
        :focus-on-return="route.hash === MCP_TOOL_DISCOVERY_ANCHOR"
        :connection-to="toolGuideConnectionLocation(serviceId, route.query)"
      />
    </div>
    <SegmentedTabs
      v-model="activeSubTab"
      :tabs="subTabs"
      class="tool-catalog-tabs"
      :aria-label="t('mcpService.tab.tools')"
    />
    <p v-if="state === 'loaded' && accessNotice" class="tool-catalog-access" role="status">
      {{ accessNotice }}
    </p>
    <div ref="panel" tabindex="-1" class="tool-catalog-panel">
      <p role="status" class="sr-only">
        {{
          state === "failed"
            ? t("mcpService.tool.catalog.failed")
            : state === "inaccessible"
              ? t("mcpService.tool.catalog.inaccessible")
              : ""
        }}
      </p>
      <div v-if="state === 'loading'" role="status" class="grid gap-2">
        <p class="tool-catalog-loading">{{ t("mcpService.tool.catalog.loading") }}</p>
        <Skeleton class="h-16 w-full" aria-hidden="true" />
      </div>
      <CollectionFeedback
        v-else-if="state === 'failed' || state === 'inaccessible'"
        kind="error"
        :title="
          t(
            state === 'failed'
              ? 'mcpService.tool.catalog.failed'
              : 'mcpService.tool.catalog.inaccessible',
          )
        "
        :description="
          t(
            state === 'failed'
              ? 'mcpService.tool.catalog.failedHint'
              : 'mcpService.tool.catalog.inaccessibleHint',
          )
        "
      >
        <Button
          v-if="state === 'failed'"
          variant="outline"
          class="tool-catalog-retry"
          @click="retry"
        >
          {{ t("mcpService.tool.catalog.retry") }}
        </Button>
      </CollectionFeedback>
      <template v-else-if="tools">
        <template v-if="activeSubTab === 'prebuilt'">
          <PrebuiltToolList
            v-if="tools.prebuilt.length"
            :tools="tools.prebuilt"
            :service-id="serviceId"
            :editable="editable"
            @refresh="handleListRefresh"
          />
          <CollectionFeedback
            v-else
            kind="empty"
            :title="t('mcpService.tool.catalog.emptyPrebuilt')"
            :description="t('mcpService.tool.catalog.emptyPrebuiltHint')"
          />
        </template>
        <CustomToolList
          v-else
          :tools="tools.custom"
          :service-id="serviceId"
          :editable="editable"
          @refresh="handleListRefresh"
        />
      </template>
    </div>
  </PageSection>
</template>

<style scoped>
.tool-catalog > :deep(.page-section-header) {
  align-items: center;
  margin-bottom: 4px;
}
.tool-catalog > :deep(.page-section-header .page-section-heading) {
  flex-basis: auto;
}
.tool-catalog-help {
  display: flex;
  flex: 1 1 25rem;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 12px;
}
.tool-catalog-help p {
  min-width: 0;
  margin: 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.5;
}
.tool-catalog-context {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px 16px;
  margin-bottom: 12px;
}
.tool-catalog-tabs {
  width: max-content;
  margin-bottom: 16px;
}
.tool-catalog-panel {
  min-width: 0;
  outline-offset: 4px;
}
.tool-catalog-access {
  margin: 0 0 12px;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}
.tool-catalog-loading {
  margin: 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}
@media (width < 768px) {
  .tool-catalog-retry {
    min-height: 40px;
  }
}
</style>
