<script setup lang="ts">
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import { ChevronRight } from "@lucide/vue";
import type { McpServiceVO } from "~/api/mcp-service";

const props = defineProps<{
  service: McpServiceVO | null;
}>();

const { t } = useI18n();

const endpointUrl = computed(() => {
  if (!props.service?.endpoint_path) return "";
  const path = props.service.endpoint_path;
  if (path.startsWith("http://") || path.startsWith("https://")) {
    return path;
  }
  if (typeof window !== "undefined") {
    return `${window.location.origin}${path.startsWith("/") ? "" : "/"}${path}`;
  }
  return path;
});

const endpointUsable = computed(() => props.service?.status === "PUBLISHED" && !!endpointUrl.value);

const configStateHint = computed(() => {
  if (props.service?.status === "DRAFT") return t("mcpService.accessConfig.publishBeforeUse");
  if (props.service?.status === "DISABLED") return t("mcpService.accessConfig.enableBeforeUse");
  return "";
});

const jsonConfigSnippet = computed(() => {
  if (!endpointUsable.value) return "";
  const code = props.service?.code || "my-mcp-service";
  const url = endpointUrl.value;

  const configObj = {
    mcpServers: {
      [code]: {
        url,
        type: "streamable-http",
        headers: {
          Authorization: "Bearer <YOUR_API_KEY>",
        },
      },
    },
  };

  return JSON.stringify(configObj, null, 2);
});
</script>

<template>
  <section class="work-surface" aria-labelledby="access-config-title">
    <div class="surface-header">
      <h2 id="access-config-title">{{ t("mcpService.accessConfig.title") }}</h2>
      <RouterLink to="/settings/api-keys" class="surface-link">
        {{ t("mcpService.accessConfig.manageApiKeys") }}
        <ChevronRight :size="15" :stroke-width="1.75" aria-hidden="true" />
      </RouterLink>
    </div>

    <div>
      <div class="access-label-row">
        <span class="access-label">{{ t("mcpService.accessConfig.endpointTitle") }}</span>
        <span class="flex flex-wrap gap-1.5">
          <StatusBadge>Streamable HTTP</StatusBadge>
          <StatusBadge>Version 2025-11-25</StatusBadge>
        </span>
      </div>
      <div class="access-endpoint">
        <span class="min-w-0 truncate font-mono text-xs" :title="endpointUrl">
          {{ endpointUrl || t("mcpService.notPublished") }}
        </span>
        <CopyButton
          v-if="endpointUsable"
          :text="endpointUrl"
          :label="t('mcpService.accessConfig.copyEndpoint')"
        />
      </div>

      <div class="access-label-row mt-4">
        <span class="access-label">{{ t("mcpService.accessConfig.configTitle") }}</span>
        <CopyButton
          v-if="!configStateHint && jsonConfigSnippet"
          class="config-copy"
          :text="jsonConfigSnippet"
          :label="t('mcpService.accessConfig.copyConfig')"
        />
      </div>
      <p v-if="configStateHint" class="access-hint">{{ configStateHint }}</p>
      <pre v-else-if="jsonConfigSnippet" tabindex="0" class="access-code">{{
        jsonConfigSnippet
      }}</pre>
    </div>
  </section>
</template>

<style scoped>
.access-label-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 6px 12px;
  margin-bottom: 6px;
}

.access-label {
  color: var(--ep-text-color-secondary);
  font-size: var(--font-size-support);
}

/* Lines up with the endpoint's copy button, which sits inside a box with 1px border and 6px
   padding. */
.config-copy {
  margin-right: 7px;
}

.access-endpoint {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  min-height: 30px;
  padding: 0 6px 0 10px;
  border: 1px solid var(--ep-border-color-lighter);
  border-radius: var(--radius-control);
  background: var(--ep-fill-color-lighter);
  color: var(--ep-text-color-primary);
}

.access-hint {
  margin: 0;
  color: var(--ep-text-color-secondary);
  font-size: var(--font-size-body);
}

.access-code {
  margin: 0;
  overflow-x: auto;
  padding: 12px 14px;
  border: 1px solid var(--ep-border-color-lighter);
  border-radius: var(--radius-control);
  background: var(--ep-fill-color-lighter);
  color: var(--ep-text-color-primary);
  font-family: var(--font-mono);
  font-size: 12px;
  line-height: 1.6;
  white-space: pre;
}
</style>
