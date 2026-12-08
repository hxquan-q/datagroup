<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import { ChevronRight } from "@lucide/vue";
import type { McpServiceVO } from "~/api/mcp-service";
import { Input } from "~/components/ui/input";
import { clients, clientConfig, resolveConnection, tokenEnv } from "./clientConnection";

const props = defineProps<{ service: McpServiceVO | null }>();
const { t } = useI18n();
const selected = ref<string>("codex");
const externalOrigin = ref("");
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

    <p v-if="blockedMessage" class="access-hint">{{ blockedMessage }}</p>
    <div v-else class="access-stack access-body">
      <label v-if="needsOrigin" class="access-stack gap-1">
        <span class="access-label">{{ t("mcpService.accessConfig.externalOrigin") }}</span>
        <Input
          v-model="externalOrigin"
          type="url"
          placeholder="https://mcp.example.com"
          spellcheck="false"
          autocomplete="off"
          :aria-invalid="connection.state === 'invalidOrigin'"
        />
        <span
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
      </label>

      <template v-if="connection.state === 'ready'">
        <section class="access-stack gap-1.5">
          <div class="access-row">
            <span class="access-label">{{ t("mcpService.accessConfig.endpointTitle") }}</span>
            <StatusBadge>Streamable HTTP</StatusBadge>
          </div>
          <div class="access-row access-endpoint">
            <code class="min-w-0 break-all">{{ connection.url }}</code>
            <CopyButton :text="connection.url" :label="t('mcpService.accessConfig.copyEndpoint')" />
          </div>
        </section>

        <section class="access-stack gap-2">
          <div class="access-row">
            <span class="access-label">{{ t("mcpService.accessConfig.clientTitle") }}</span>
            <SegmentedTabs
              v-model="selected"
              :tabs="clientTabs"
              class="client-switch"
              :aria-label="t('mcpService.accessConfig.clientTitle')"
            />
          </div>
          <div role="tabpanel" :aria-label="active.label" class="access-stack gap-2">
            <p class="access-hint">{{ t("mcpService.accessConfig.keyHint", { env: tokenEnv }) }}</p>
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
        <section class="access-check">
          <h3 class="access-label">{{ t("mcpService.accessConfig.verifyTitle") }}</h3>
          <p class="access-hint">
            {{ t("mcpService.accessConfig.verifyHint", { code: connection.code }) }}
          </p>
        </section>
      </template>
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
.client-switch {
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
.access-check {
  border-top: 1px solid var(--ep-border-color-lighter);
  padding-top: 12px;
}
</style>
