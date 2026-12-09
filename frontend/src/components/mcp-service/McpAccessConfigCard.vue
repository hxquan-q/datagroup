<script setup lang="ts">
import { computed, ref, useId, watch } from "vue";
import { useI18n } from "vue-i18n";
import { ArrowLeft, ArrowUpRight, CircleAlert, Download, Info, Terminal } from "@lucide/vue";
import type { RouteLocationRaw } from "vue-router";
import type { McpServiceVO } from "~/api/mcp-service";
import { Alert, AlertDescription, AlertTitle } from "~/components/ui/alert";
import { Skeleton } from "~/components/ui/skeleton";
import { Button } from "~/components/ui/button";
import { Input } from "~/components/ui/input";
import { clients, clientConfig, resolveConnection, tokenEnv } from "./clientConnection";
import { publishedVerification } from "./publishedVerification";
import McpCopyFeedback from "./McpCopyFeedback.vue";

const props = defineProps<{
  service: McpServiceVO | null;
  serviceRead: "loading" | "loaded" | "failed" | "inaccessible";
  canManageService: boolean;
  releasesTo: RouteLocationRaw;
  directoryTo: RouteLocationRaw;
  availabilityTo: RouteLocationRaw;
  toolGuideReturn?: RouteLocationRaw;
}>();
const emit = defineEmits<{ retry: [] }>();
const panel = ref<HTMLElement>();

function retry() {
  panel.value?.focus({ preventScroll: true });
  emit("retry");
}
const { t } = useI18n();
const selected = ref<string>("codex");
const view = ref<string>("configure");
const originId = useId();
const headingId = useId();
const externalOrigin = ref("");
type CopyTarget = "endpoint" | "config" | "command";
const copyFeedback = ref<{ target: CopyTarget; state: "copied" | "failed" } | null>(null);
function onCopyResult(target: CopyTarget, success: boolean) {
  copyFeedback.value = { target, state: success ? "copied" : "failed" };
}
const feedbackFor = (target: CopyTarget) =>
  copyFeedback.value?.target === target ? copyFeedback.value.state : null;
const views = computed(() => [
  { key: "configure", label: t("mcpService.accessConfig.configureTab") },
  { key: "verify", label: t("mcpService.accessConfig.verifyTab") },
]);
const httpMode = ref("probe");
const httpModes = computed(() => [
  { key: "probe", label: t("mcpService.accessConfig.probeHttp") },
  { key: "authenticated", label: t("mcpService.accessConfig.authenticateHttp") },
]);
const verification = computed(() =>
  publishedVerification(props.service, externalOrigin.value, httpMode.value === "authenticated"),
);
watch(
  [() => props.service?.id, () => props.service?.endpoint_path, externalOrigin, view],
  () => {
    httpMode.value = "probe";
  },
  { flush: "sync" },
);
const prerequisiteHints = computed(() => ({
  needsEndpoint: t("mcpService.accessConfig.needsEndpoint"),
  needsVersion: t("mcpService.accessConfig.needsVersion"),
  unsafeEndpoint: t("mcpService.accessConfig.unsafeEndpoint"),
}));
const verifierUrl = import.meta.env.BASE_URL + "datagroup-verify.py";
watch([() => props.service?.id, () => props.service?.endpoint_path], () => {
  externalOrigin.value = "";
});
const active = computed(
  () => clients.find((client) => client.key === selected.value) ?? clients[0],
);
const clientTabs = clients.map(({ key, label }) => ({ key, label }));
const connection = computed(() => resolveConnection(props.service, externalOrigin.value));
const remoteHttp = computed(
  () => connection.value.state === "ready" && connection.value.remoteHttp,
);
const probeOnly = computed(() => remoteHttp.value && httpMode.value === "probe");
const snippet = computed(() => clientConfig(connection.value, active.value.key));
watch([connection, selected, view, httpMode], () => (copyFeedback.value = null));
const needsOrigin = computed(
  () =>
    props.service?.status === "PUBLISHED" &&
    props.service.endpoint_path === `/${props.service.code}/mcp`,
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
</script>

<template>
  <WorkSurface density="compact" :title="t('mcpService.accessConfig.title')">
    <template v-if="serviceRead === 'loaded' && service?.status === 'PUBLISHED'" #actions>
      <RouterLink :to="{ path: '/chat', query: { service: service.id } }" class="surface-link">
        {{ t("assistantChat.askWithService") }}
      </RouterLink>
      <RouterLink
        v-if="connection.state === 'ready'"
        to="/settings/api-keys"
        class="surface-link"
        target="_blank"
        rel="noopener noreferrer"
        :aria-label="t('mcpService.accessConfig.manageApiKeysNewTab')"
        :title="t('mcpService.accessConfig.manageApiKeysNewTab')"
      >
        {{ t("mcpService.accessConfig.manageApiKeys") }}
        <ArrowUpRight :size="15" :stroke-width="1.75" aria-hidden="true" />
      </RouterLink>
    </template>

    <RouterLink
      v-if="toolGuideReturn"
      :to="toolGuideReturn"
      class="surface-link access-tool-return"
    >
      <ArrowLeft :size="15" :stroke-width="1.75" aria-hidden="true" />
      {{ t("mcpService.accessConfig.backToToolGuide") }}
    </RouterLink>
    <div ref="panel" tabindex="-1" class="access-panel">
      <div v-if="serviceRead === 'loading'" class="access-stack gap-2" role="status">
        <p class="access-hint">{{ t("mcpService.accessConfig.loadingDetails") }}</p>
        <Skeleton aria-hidden="true" class="h-8 w-full" />
      </div>
      <Alert
        v-else-if="serviceRead === 'failed' || serviceRead === 'inaccessible'"
        class="access-alert"
      >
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
            class="access-state-action mt-2"
            @click="retry"
          >
            {{ t("mcpService.accessConfig.retryDetails") }}
          </Button>
          <Button v-else as-child variant="outline" size="sm" class="access-state-action mt-2">
            <RouterLink :to="directoryTo">{{
              t("mcpService.accessConfig.backToServices")
            }}</RouterLink>
          </Button>
        </AlertDescription>
      </Alert>
      <div v-else-if="blockedMessage" class="access-blocked">
        <Info :size="16" :stroke-width="1.75" aria-hidden="true" />
        <div class="access-stack gap-2">
          <p class="access-hint" role="status">{{ blockedMessage }}</p>
          <Button
            v-if="connection.state === 'draft'"
            as-child
            variant="outline"
            size="sm"
            class="access-state-action w-fit"
          >
            <RouterLink :to="releasesTo">{{
              t("mcpService.accessConfig.viewReleases")
            }}</RouterLink>
          </Button>
          <template v-else-if="connection.state === 'disabled'">
            <Button
              v-if="canManageService"
              as-child
              variant="outline"
              size="sm"
              class="access-state-action w-fit"
            >
              <RouterLink :to="availabilityTo">
                {{ t("mcpService.configuration.manageAvailability") }}
              </RouterLink>
            </Button>
            <p v-else class="access-hint">
              {{ t("mcpService.accessConfig.askServiceManager") }}
            </p>
          </template>
        </div>
      </div>
      <div v-else class="access-stack access-body">
        <SegmentedTabs
          v-model="view"
          :tabs="views"
          class="access-switch"
          :aria-label="t('mcpService.accessConfig.title')"
        />
        <div
          class="access-stack access-body"
          role="tabpanel"
          :aria-label="views.find((v) => v.key === view)?.label"
        >
          <div v-if="needsOrigin" class="access-stack gap-1">
            <label :for="originId" class="access-label">{{
              t("mcpService.accessConfig.externalOrigin")
            }}</label>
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
              class="access-hint"
              :class="{ 'text-destructive': connection.state === 'invalidOrigin' }"
            >
              {{
                t(
                  connection.state === "invalidOrigin"
                    ? "mcpService.accessConfig.invalidOrigin"
                    : "mcpService.accessConfig.originHint",
                  { path: service?.endpoint_path },
                )
              }}
            </span>
          </div>

          <p
            v-if="view === 'configure' && connection.state === 'ready'"
            class="access-scope access-hint"
          >
            {{ t("mcpService.accessConfig.scopeHint") }}
          </p>

          <template v-if="connection.state === 'ready'">
            <section v-if="view === 'configure'" class="access-stack gap-1.5">
              <div class="access-row">
                <span class="access-label">{{ t("mcpService.accessConfig.endpointTitle") }}</span>
                <StatusBadge>Streamable HTTP</StatusBadge>
              </div>
              <div class="access-row access-endpoint">
                <code class="min-w-0 break-all">{{ connection.url }}</code>
                <CopyButton
                  :text="connection.url"
                  :label="t('mcpService.accessConfig.copyEndpoint')"
                  inline-feedback
                  @result="onCopyResult('endpoint', $event)"
                />
              </div>
              <p v-if="connection.remoteHttp" class="access-hint" role="note">
                {{ t("mcpService.accessConfig.httpHint") }}
              </p>
              <McpCopyFeedback :state="feedbackFor('endpoint')" />
            </section>

            <section v-if="view === 'configure'" class="access-stack gap-2">
              <div class="access-row">
                <span class="access-label">{{ t("mcpService.accessConfig.clientTitle") }}</span>
                <SegmentedTabs
                  v-model="selected"
                  :tabs="clientTabs"
                  class="access-switch"
                  :aria-label="t('mcpService.accessConfig.clientTitle')"
                />
              </div>
              <div role="tabpanel" :aria-label="active.label" class="access-stack gap-2">
                <p class="access-hint">
                  {{ t("mcpService.accessConfig.keyHint", { env: tokenEnv }) }}
                </p>
                <div class="access-file">
                  <div class="access-row access-file-heading">
                    <code>{{ active.file }}</code>
                    <CopyButton
                      :text="snippet"
                      :label="t('mcpService.accessConfig.copyConfig')"
                      inline-feedback
                      @result="onCopyResult('config', $event)"
                    />
                    <McpCopyFeedback :state="feedbackFor('config')" />
                  </div>
                  <pre tabindex="0" class="access-code"><code>{{ snippet }}</code></pre>
                </div>
                <div class="access-row">
                  <p class="access-hint">{{ t("mcpService.accessConfig.mergeHint") }}</p>
                  <a
                    class="surface-link"
                    :href="active.docs"
                    target="_blank"
                    rel="noopener noreferrer"
                    >{{ t("mcpService.accessConfig.clientDocs", { client: active.label }) }}</a
                  >
                </div>
              </div>
            </section>
          </template>

          <section v-if="view === 'verify'" class="access-stack gap-3" :aria-labelledby="headingId">
            <div class="access-row">
              <h3 :id="headingId" class="access-label inline-flex items-center gap-2">
                <Terminal :size="16" :stroke-width="1.75" aria-hidden="true" />
                {{ t("mcpService.accessConfig.verifyTitle") }}
              </h3>
              <StatusBadge v-if="verification.state === 'ready'">
                {{ t("mcpService.accessConfig.snapshot", { version: verification.version }) }}
              </StatusBadge>
            </div>
            <p v-if="verification.state !== 'ready'" class="access-hint" role="status">
              {{ prerequisiteHints[verification.state] }}
            </p>
            <template v-else>
              <template v-if="remoteHttp">
                <SegmentedTabs
                  v-model="httpMode"
                  :tabs="httpModes"
                  class="access-switch"
                  :aria-label="t('mcpService.accessConfig.verifyTitle')"
                />
                <p class="access-hint" role="status">
                  {{
                    t(
                      httpMode === "probe"
                        ? "mcpService.accessConfig.verifyHttpHint"
                        : "mcpService.accessConfig.httpHint",
                    )
                  }}
                </p>
              </template>
              <ol class="access-steps">
                <li>
                  <h4 class="access-label">{{ t("mcpService.accessConfig.prepareTitle") }}</h4>
                  <p v-if="!probeOnly" class="access-hint">
                    {{ t("mcpService.accessConfig.prepareHint", { env: tokenEnv }) }}
                  </p>
                  <Button as-child variant="outline" class="mt-2 w-fit">
                    <a :href="verifierUrl" download="datagroup-verify.py">
                      <Download :size="15" :stroke-width="1.75" aria-hidden="true" />
                      {{ t("mcpService.accessConfig.downloadVerifier") }}
                    </a>
                  </Button>
                </li>
                <li>
                  <h4 class="access-label">{{ t("mcpService.accessConfig.runTitle") }}</h4>
                  <p class="access-hint">{{ t("mcpService.accessConfig.runHint") }}</p>
                  <div class="access-file mt-2">
                    <div class="access-row access-file-heading">
                      <span>{{ t("mcpService.accessConfig.localTerminal") }}</span>
                      <CopyButton
                        :text="verification.command"
                        :label="t('mcpService.accessConfig.copyCommand')"
                        inline-feedback
                        @result="onCopyResult('command', $event)"
                      />
                      <McpCopyFeedback :state="feedbackFor('command')" />
                    </div>
                    <pre
                      tabindex="0"
                      class="access-code access-command"
                    ><code>{{ verification.command }}</code></pre>
                  </div>
                </li>
              </ol>
              <p class="access-hint access-boundary">
                <strong>{{ t("mcpService.accessConfig.resultTitle") }}</strong>
                {{
                  t(
                    probeOnly
                      ? "mcpService.accessConfig.probeResult"
                      : "mcpService.accessConfig.resultHint",
                  )
                }}
              </p>
            </template>
          </section>
        </div>
      </div>
    </div>
  </WorkSurface>
</template>

<style scoped>
.access-tool-return {
  width: fit-content;
  margin-bottom: 12px;
}
.access-panel {
  min-width: 0;
  outline-offset: 4px;
}
.access-alert {
  border-color: var(--stroke-default);
  background: var(--surface-subtle);
}
.access-alert > svg {
  color: var(--status-warning);
}
.access-blocked {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr);
  align-items: start;
  gap: 10px;
  color: var(--ink-secondary);
}
.access-blocked > svg {
  margin-top: 2px;
}
.access-scope {
  padding-block: 8px;
  border-block: 1px solid var(--stroke-default);
}
.access-stack {
  display: grid;
  min-width: 0;
  grid-template-columns: minmax(0, 1fr);
}
.access-body {
  gap: 12px;
}
.access-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 6px 12px;
}
.access-label {
  margin: 0;
  color: var(--ink-primary);
  font-size: var(--font-size-body);
  font-weight: 600;
}
.access-hint {
  margin: 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.6;
  overflow-wrap: anywhere;
}
.access-hint.text-destructive {
  color: var(--color-destructive);
}
.access-switch {
  width: max-content;
}
.access-file,
.access-endpoint {
  min-width: 0;
  border: 1px solid var(--ep-border-color-lighter);
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
}
.access-endpoint,
.access-file-heading {
  padding: 4px 8px 4px 12px;
  font-family: var(--font-mono);
  font-size: var(--font-size-support);
}
.access-endpoint {
  flex-wrap: nowrap;
}
.access-file-heading {
  border-bottom: 1px solid var(--ep-border-color-lighter);
}
.access-code {
  max-width: 100%;
  overflow-x: auto;
  margin: 0;
  padding: 10px 12px;
  font: 12px/1.6 var(--font-mono);
}
.access-steps {
  list-style: none;
  margin: 0;
  padding: 0;
  counter-reset: step;
}
.access-steps li {
  position: relative;
  min-width: 0;
  counter-increment: step;
  padding-inline-start: 32px;
}
.access-steps li + li {
  margin-top: 12px;
}
.access-steps li::before {
  content: counter(step);
  position: absolute;
  inset-inline-start: 0;
  inset-block-start: 0;
  display: grid;
  place-items: center;
  width: 22px;
  height: 22px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-pill);
  color: var(--ink-secondary);
  font: 600 var(--font-size-support)/1 var(--font-mono);
}
.access-code code {
  padding: 0;
  background: transparent;
  color: var(--ink-primary);
  font: inherit;
}
.access-command {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.access-boundary {
  padding-block-start: 12px;
  border-top: 1px solid var(--stroke-default);
}
.access-boundary strong {
  color: var(--ink-primary);
}
@media (width < 768px) {
  .access-tool-return,
  .access-state-action,
  .access-body :deep(.copy-button) {
    min-width: 40px;
    min-height: 40px;
  }
}
</style>
