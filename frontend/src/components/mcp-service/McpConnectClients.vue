<script setup lang="ts">
import { computed, nextTick, ref, useId, watch } from "vue";
import { useRoute } from "vue-router";
import { useI18n } from "vue-i18n";
import { ArrowLeft, ArrowUpRight, CircleAlert, Info } from "@lucide/vue";
import type { McpServiceVO } from "~/api/mcp-service";
import type { InfoListItem } from "~/components/common/InfoList.vue";
import { Alert, AlertDescription, AlertTitle } from "~/components/ui/alert";
import { Button } from "~/components/ui/button";
import { Checkbox } from "~/components/ui/checkbox";
import { Input } from "~/components/ui/input";
import { Skeleton } from "~/components/ui/skeleton";
import { useMcpServiceAccess } from "~/composables/useMcpServiceAccess";
import { mcpDirectoryLocation } from "~/utils/mcp-directory";
import {
  clients,
  clientSetup,
  resolveConnection,
  serviceKeyEnv,
  type Client,
} from "./clientConnection";
import { MCP_OVERVIEW_ANCHORS, focusMcpOverviewDestination } from "./mcp-overview-destinations";
import { connectionReturnToToolGuide } from "./mcp-tool-discovery-route";
import type { ToolDraftAccess } from "./tool-draft-access";
import McpCodeBlock from "./McpCodeBlock.vue";
import McpCopyFeedback from "./McpCopyFeedback.vue";
import McpPublishedVerification from "./McpPublishedVerification.vue";
import McpServiceKeyField from "./McpServiceKeyField.vue";

const props = defineProps<{
  serviceId: string;
  service: McpServiceVO | null;
  serviceRead: "loading" | "loaded" | "failed" | "inaccessible";
  draftAccess: ToolDraftAccess;
}>();
const emit = defineEmits<{ retry: [] }>();

const { t } = useI18n();
const route = useRoute();
const originId = useId();
const inlineKeyId = useId();
const base = computed(() => `/mcp-services/${encodeURIComponent(props.serviceId)}`);
const sectionTo = (key: string) => ({ path: `${base.value}/${key}`, query: route.query });
const toolGuideReturn = computed(() => connectionReturnToToolGuide(props.serviceId, route.query));

const externalOrigin = ref("");
watch([() => props.service?.id, () => props.service?.endpoint_path], () => {
  externalOrigin.value = "";
});
const connection = computed(() => resolveConnection(props.service, externalOrigin.value));
const endpointCopy = ref<"copied" | "failed" | null>(null);
watch(
  () => connection.value,
  () => (endpointCopy.value = null),
);
const needsOrigin = computed(
  () =>
    props.service?.status === "PUBLISHED" &&
    props.service.endpoint_path === `/${props.service.code}/mcp`,
);
const remoteHttp = computed(
  () => connection.value.state === "ready" && !!connection.value.remoteHttp,
);
const blockedMessage = computed(() => {
  switch (connection.value.state) {
    case "draft":
      return t("mcpService.accessConfig.publishBeforeUse");
    case "disabled":
      return t("mcpService.accessConfig.enableBeforeUse");
    case "unavailable":
      return t("mcpService.accessConfig.unavailable");
    default:
      return "";
  }
});

const editable = computed(() => props.draftAccess === "edit");
const access = useMcpServiceAccess(
  () => props.serviceId,
  () => editable.value && props.serviceRead === "loaded",
);
const serviceKey = computed(() => (editable.value ? access.data.value?.access_key : undefined));
const revealed = ref(false);
const inlineKey = ref(false);
watch(serviceKey, () => (revealed.value = false));
const env = computed(() => (props.service ? serviceKeyEnv(props.service.code) : ""));

const selected = ref<string>(clients[0].key);
const clientLabel = (key: Client) => t(`mcpService.connect.clients.${key}`);
const clientTabs = computed(() => clients.map(({ key }) => ({ key, label: clientLabel(key) })));
const active = computed(() => {
  const client = clients.find((client) => client.key === selected.value) ?? clients[0];
  return { ...client, label: clientLabel(client.key) };
});
const workbuddy = computed(() => active.value.key.startsWith("workbuddy"));
const setup = computed(() =>
  clientSetup(
    connection.value,
    active.value.key,
    inlineKey.value && serviceKey.value ? serviceKey.value : undefined,
  ),
);
const difyFacts = computed<InfoListItem[]>(() => {
  if (connection.value.state !== "ready") return [];
  const key = inlineKey.value ? serviceKey.value : undefined;
  return [
    {
      key: "url",
      label: t("mcpService.connect.dify.url"),
      value: connection.value.url,
      mono: true,
      copyable: true,
      wrap: true,
    },
    {
      key: "identifier",
      label: t("mcpService.connect.dify.identifier"),
      value: connection.value.code,
      mono: true,
      copyable: true,
    },
    {
      key: "header",
      label: t("mcpService.connect.dify.header"),
      value: "Authorization",
      mono: true,
    },
    {
      key: "headerValue",
      label: t("mcpService.connect.dify.headerValue"),
      value: key ? `Bearer ${key}` : t("mcpService.connect.dify.headerPlaceholder"),
      mono: true,
      copyable: !!key,
      wrap: true,
    },
  ];
});

const panel = ref<HTMLElement>();
function retry() {
  panel.value?.focus({ preventScroll: true });
  emit("retry");
}
watch(
  () => [route.hash, props.serviceRead],
  async () => {
    if (props.serviceRead !== "loaded") return;
    await nextTick();
    focusMcpOverviewDestination(route.hash, ["connection"]);
  },
  { immediate: true, flush: "post" },
);
</script>

<template>
  <WorkSurface fill-available density="compact">
    <RouterLink v-if="toolGuideReturn" :to="toolGuideReturn" class="surface-link connect-return">
      <ArrowLeft :size="15" :stroke-width="1.75" aria-hidden="true" />
      {{ t("mcpService.accessConfig.backToToolGuide") }}
    </RouterLink>
    <PageSection
      :id="MCP_OVERVIEW_ANCHORS.connection"
      :title="t('mcpService.tab.connect')"
      compact-heading
    >
      <div ref="panel" tabindex="-1" class="connect-panel">
        <div v-if="serviceRead === 'loading'" class="grid gap-2" role="status">
          <p class="connect-hint">{{ t("mcpService.accessConfig.loadingDetails") }}</p>
          <Skeleton aria-hidden="true" class="h-8 w-full" />
        </div>
        <Alert v-else-if="serviceRead !== 'loaded' || !service" class="connect-alert">
          <CircleAlert aria-hidden="true" />
          <AlertTitle>{{ t("mcpService.accessConfig.loadFailed") }}</AlertTitle>
          <AlertDescription>
            <p>
              {{
                t(
                  serviceRead === "inaccessible"
                    ? "mcpService.accessConfig.inaccessible"
                    : "mcpService.accessConfig.loadFailedHint",
                )
              }}
            </p>
            <Button
              v-if="serviceRead === 'failed'"
              variant="outline"
              size="sm"
              class="mt-2 max-md:min-h-10"
              @click="retry"
            >
              {{ t("mcpService.accessConfig.retryDetails") }}
            </Button>
            <Button v-else as-child variant="outline" size="sm" class="mt-2 max-md:min-h-10">
              <RouterLink :to="mcpDirectoryLocation(route.query)">
                {{ t("mcpService.accessConfig.backToServices") }}
              </RouterLink>
            </Button>
          </AlertDescription>
        </Alert>
        <div v-else-if="blockedMessage" class="connect-blocked">
          <Info :size="16" :stroke-width="1.75" aria-hidden="true" />
          <div class="grid gap-2">
            <p class="connect-hint" role="status">{{ blockedMessage }}</p>
            <Button
              v-if="connection.state === 'draft'"
              as-child
              variant="outline"
              size="sm"
              class="w-fit max-md:min-h-10"
            >
              <RouterLink :to="sectionTo('version')">
                {{ t("mcpService.accessConfig.viewReleases") }}
              </RouterLink>
            </Button>
            <template v-else-if="connection.state === 'disabled'">
              <Button
                v-if="editable"
                as-child
                variant="outline"
                size="sm"
                class="w-fit max-md:min-h-10"
              >
                <RouterLink :to="{ ...sectionTo('basic'), hash: '#service-availability' }">
                  {{ t("mcpService.configuration.manageAvailability") }}
                </RouterLink>
              </Button>
              <p v-else class="connect-hint">
                {{ t("mcpService.accessConfig.askServiceManager") }}
              </p>
            </template>
          </div>
        </div>

        <ol v-else class="connect-steps">
          <li>
            <h3 class="connect-step-title">{{ t("mcpService.connect.keyStep") }}</h3>
            <template v-if="editable">
              <div v-if="access.isPending.value" class="grid gap-2" role="status">
                <span class="sr-only">{{ t("mcpService.serviceKey.loading") }}</span>
                <Skeleton aria-hidden="true" class="h-7 w-72 max-w-full" />
              </div>
              <div
                v-else-if="access.isError.value"
                class="flex flex-wrap items-center gap-2"
                role="status"
              >
                <p class="connect-hint">{{ t("mcpService.serviceKey.loadFailed") }}</p>
                <Button
                  variant="outline"
                  size="sm"
                  class="max-md:min-h-10"
                  @click="access.refetch()"
                >
                  {{ t("mcpService.serviceKey.retry") }}
                </Button>
              </div>
              <template v-else-if="serviceKey">
                <div class="flex flex-wrap items-center gap-x-4 gap-y-2">
                  <McpServiceKeyField v-model:revealed="revealed" :value="serviceKey" />
                  <RouterLink :to="sectionTo('access')" class="surface-link">
                    {{ t("mcpService.connect.manageKey") }}
                  </RouterLink>
                </div>
                <div class="connect-inline-key">
                  <Checkbox
                    :id="inlineKeyId"
                    :model-value="inlineKey"
                    @update:model-value="inlineKey = $event === true"
                  />
                  <label :for="inlineKeyId">{{ t("mcpService.connect.inlineKey") }}</label>
                </div>
                <p class="connect-hint">
                  {{
                    t(
                      inlineKey
                        ? "mcpService.connect.inlineKeyHint"
                        : workbuddy
                          ? "mcpService.connect.workbuddyKeyHint"
                          : "mcpService.connect.keyEnvHint",
                      { env },
                    )
                  }}
                </p>
              </template>
            </template>
            <p v-else-if="draftAccess === 'checking'" class="connect-hint" role="status">
              {{ t("mcpService.configuration.checking") }}
            </p>
            <p v-else class="connect-hint">
              {{
                t(
                  workbuddy
                    ? "mcpService.connect.workbuddyKeyFromManager"
                    : "mcpService.connect.keyFromManager",
                  { env },
                )
              }}
            </p>
          </li>

          <li>
            <h3 class="connect-step-title">{{ t("mcpService.connect.clientStep") }}</h3>
            <div v-if="needsOrigin" class="grid gap-1">
              <label :for="originId" class="connect-label">
                {{ t("mcpService.accessConfig.externalOrigin") }}
              </label>
              <Input
                :id="originId"
                v-model="externalOrigin"
                :aria-describedby="originId + '-hint'"
                type="url"
                placeholder="https://mcp.example.com"
                spellcheck="false"
                autocomplete="off"
                :aria-invalid="connection.state === 'invalidOrigin'"
              />
              <span
                :id="originId + '-hint'"
                class="connect-hint"
                :class="{ 'is-invalid': connection.state === 'invalidOrigin' }"
              >
                {{
                  t(
                    connection.state === "invalidOrigin"
                      ? "mcpService.accessConfig.invalidOrigin"
                      : "mcpService.accessConfig.originHint",
                    { path: service.endpoint_path },
                  )
                }}
              </span>
            </div>
            <template v-if="connection.state === 'ready'">
              <div class="connect-endpoint">
                <StatusBadge variant="tag">Streamable HTTP</StatusBadge>
                <code class="min-w-0 break-all">{{ connection.url }}</code>
                <CopyButton
                  :text="connection.url"
                  :label="t('mcpService.accessConfig.copyEndpoint')"
                  inline-feedback
                  @result="endpointCopy = $event ? 'copied' : 'failed'"
                />
              </div>
              <McpCopyFeedback :state="endpointCopy" />
              <p v-if="remoteHttp" class="connect-hint" role="note">
                {{ t("mcpService.accessConfig.httpHint") }}
              </p>
              <SegmentedTabs
                v-model="selected"
                :tabs="clientTabs"
                :aria-label="t('mcpService.connect.clientStep')"
              />
              <div role="tabpanel" :aria-label="active.label" class="grid min-w-0 gap-2">
                <div v-if="setup.installLink" class="flex flex-wrap items-center gap-x-3 gap-y-1">
                  <Button as-child class="w-fit max-md:min-h-10">
                    <a :href="setup.installLink">
                      {{ t("mcpService.connect.install", { client: active.label }) }}
                    </a>
                  </Button>
                  <span class="connect-hint">
                    {{ t("mcpService.connect.installHint", { client: active.label }) }}
                  </span>
                </div>
                <template v-if="active.key === 'dify'">
                  <p class="connect-hint">{{ t("mcpService.connect.dify.steps") }}</p>
                  <InfoList :items="difyFacts" />
                </template>
                <p v-if="active.key === 'http'" class="connect-hint">
                  {{ t("mcpService.connect.httpHint") }}
                </p>
                <McpCodeBlock
                  v-if="setup.command"
                  :caption="t('mcpService.connect.terminal')"
                  :text="setup.command"
                  :copy-label="t('mcpService.accessConfig.copyCommand')"
                  :wrap="active.key === 'claude'"
                />
                <template v-if="setup.config && active.file">
                  <p v-if="active.key === 'claude'" class="connect-hint">
                    {{ t("mcpService.connect.claudeProjectHint") }}
                  </p>
                  <McpCodeBlock
                    :caption="active.file"
                    :text="setup.config"
                    :copy-label="t('mcpService.accessConfig.copyConfig')"
                  />
                  <p class="connect-hint">{{ t("mcpService.accessConfig.mergeHint") }}</p>
                  <p v-if="workbuddy" class="connect-hint">
                    {{
                      t(
                        active.key === "workbuddy-intl"
                          ? "mcpService.connect.workbuddyIntlHint"
                          : "mcpService.connect.workbuddyHint",
                      )
                    }}
                  </p>
                </template>
                <a
                  class="surface-link w-fit"
                  :href="active.docs"
                  target="_blank"
                  rel="noopener noreferrer"
                >
                  {{ t("mcpService.accessConfig.clientDocs", { client: active.label }) }}
                  <ArrowUpRight :size="15" :stroke-width="1.75" aria-hidden="true" />
                </a>
              </div>
            </template>
          </li>

          <li>
            <h3 class="connect-step-title">{{ t("mcpService.connect.verifyStep") }}</h3>
            <McpPublishedVerification
              :service="service"
              :external-origin="externalOrigin"
              :remote-http="remoteHttp"
            />
          </li>
        </ol>
      </div>
    </PageSection>
  </WorkSurface>
</template>

<style scoped>
.connect-return {
  width: fit-content;
}

.connect-panel {
  min-width: 0;
  outline-offset: 4px;
}

.connect-alert {
  border-color: var(--stroke-default);
  background: var(--surface-subtle);
}

.connect-alert > svg {
  color: var(--status-warning);
}

.connect-blocked {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr);
  align-items: start;
  gap: 10px;
  color: var(--ink-secondary);
}

.connect-blocked > svg {
  margin-top: 2px;
}

.connect-hint {
  margin: 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.6;
  overflow-wrap: anywhere;
}

.connect-hint.is-invalid {
  color: var(--color-destructive);
}

.connect-label {
  color: var(--ink-primary);
  font-size: var(--font-size-body);
  font-weight: 600;
}

.connect-steps {
  display: grid;
  gap: 24px;
  margin: 0;
  padding: 0;
  list-style: none;
  counter-reset: step;
}

.connect-steps > li {
  position: relative;
  display: grid;
  min-width: 0;
  align-content: start;
  gap: 10px;
  padding-inline-start: 34px;
  counter-increment: step;
}

.connect-steps > li::before {
  content: counter(step);
  position: absolute;
  inset-block-start: 0;
  inset-inline-start: 0;
  display: grid;
  place-items: center;
  width: 22px;
  height: 22px;
  border: 1px solid var(--selection-border);
  border-radius: var(--radius-pill);
  background: var(--brand-soft);
  color: var(--brand-link);
  font: 600 var(--font-size-support) / 1 var(--font-mono);
}

.connect-step-title {
  margin: 0;
  color: var(--ink-heading);
  font-size: var(--font-size-body);
  font-weight: 600;
  line-height: 22px;
}

.connect-inline-key {
  display: flex;
  align-items: center;
  gap: 8px;
  color: var(--ink-secondary);
  font-size: var(--font-size-body);
}

.connect-endpoint {
  display: flex;
  min-width: 0;
  align-items: center;
  gap: 8px;
  padding: 6px 10px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
  font-family: var(--font-mono);
  font-size: var(--font-size-support);
}

.connect-endpoint code {
  flex: 1 1 auto;
  padding: 0;
  background: transparent;
  color: var(--ink-primary);
}

@media (width < 768px) {
  .connect-return,
  .connect-endpoint :deep(.copy-button) {
    min-width: 40px;
    min-height: 40px;
  }

  .connect-steps > li {
    padding-inline-start: 0;
    padding-block-start: 30px;
  }
}
</style>
