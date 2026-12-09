<script setup lang="ts">
import { computed, ref, useId, watch } from "vue";
import { useI18n } from "vue-i18n";
import { ChevronRight, Download, Terminal } from "@lucide/vue";
import type { McpServiceVO } from "~/api/mcp-service";
import { Button } from "~/components/ui/button";
import { Input } from "~/components/ui/input";
import { clients, clientConfig, resolveConnection, tokenEnv } from "./clientConnection";
import { publishedVerification } from "./publishedVerification";

const props = defineProps<{ service: McpServiceVO | null }>();
const { t } = useI18n();
const selected = ref<string>("codex");
const view = ref<string>("configure");
const originId = useId();
const headingId = useId();
const externalOrigin = ref("");
const views = computed(() => [
  { key: "configure", label: t("mcpService.accessConfig.configureTab") },
  { key: "verify", label: t("mcpService.accessConfig.verifyTab") },
]);
const verification = computed(() => publishedVerification(props.service, externalOrigin.value));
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
const snippet = computed(() => clientConfig(connection.value, active.value.key));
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
  <WorkSurface :title="t('mcpService.accessConfig.title')">
    <template #actions>
      <RouterLink to="/settings/api-keys" class="surface-link">
        {{ t("mcpService.accessConfig.manageApiKeys") }}
        <ChevronRight :size="15" :stroke-width="1.75" aria-hidden="true" />
      </RouterLink>
    </template>

    <p v-if="blockedMessage" class="access-hint" role="status">{{ blockedMessage }}</p>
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
              />
            </div>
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
                  <CopyButton :text="snippet" :label="t('mcpService.accessConfig.copyConfig')" />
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
            <ol class="access-steps">
              <li>
                <h4 class="access-label">{{ t("mcpService.accessConfig.prepareTitle") }}</h4>
                <p class="access-hint">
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
                    />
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
              {{ t("mcpService.accessConfig.resultHint") }}
            </p>
          </template>
        </section>
      </div>
    </div>
  </WorkSurface>
</template>

<style scoped>
.access-stack {
  display: grid;
  min-width: 0;
}
.access-body {
  gap: 16px;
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
  margin-top: 16px;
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
  .access-body :deep(.copy-button) {
    min-width: 40px;
    min-height: 40px;
  }
}
</style>
