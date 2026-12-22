<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import { Download } from "@lucide/vue";
import type { McpServiceVO } from "~/api/mcp-service";
import { Button } from "~/components/ui/button";
import { serviceKeyEnv } from "./clientConnection";
import { publishedVerification } from "./publishedVerification";
import McpCodeBlock from "./McpCodeBlock.vue";

const props = defineProps<{
  service: McpServiceVO;
  externalOrigin: string;
  remoteHttp: boolean;
}>();
const { t } = useI18n();
const httpMode = ref("probe");
const httpModes = computed(() => [
  { key: "probe", label: t("mcpService.accessConfig.probeHttp") },
  { key: "authenticated", label: t("mcpService.accessConfig.authenticateHttp") },
]);
const verification = computed(() =>
  publishedVerification(props.service, props.externalOrigin, httpMode.value === "authenticated"),
);
const probeOnly = computed(() => props.remoteHttp && httpMode.value === "probe");
const env = computed(() => serviceKeyEnv(props.service.code));
const verifierUrl = import.meta.env.BASE_URL + "datagroup-verify.py";
watch(
  [() => props.service.id, () => props.service.endpoint_path, () => props.externalOrigin],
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
</script>

<template>
  <div class="grid min-w-0 gap-2">
    <p v-if="verification.state !== 'ready'" class="verify-hint" role="status">
      {{ prerequisiteHints[verification.state] }}
    </p>
    <template v-else>
      <div class="flex flex-wrap items-center gap-x-3 gap-y-2">
        <StatusBadge variant="tag">
          {{ t("mcpService.accessConfig.snapshot", { version: verification.version }) }}
        </StatusBadge>
        <SegmentedTabs
          v-if="remoteHttp"
          v-model="httpMode"
          :tabs="httpModes"
          class="w-max"
          :aria-label="t('mcpService.accessConfig.verifyTitle')"
        />
      </div>
      <p v-if="remoteHttp" class="verify-hint" role="status">
        {{
          t(
            httpMode === "probe"
              ? "mcpService.accessConfig.verifyHttpHint"
              : "mcpService.accessConfig.httpHint",
          )
        }}
      </p>
      <p class="verify-hint">
        {{
          t(
            probeOnly
              ? "mcpService.accessConfig.prepareProbeHint"
              : "mcpService.accessConfig.prepareHint",
            { env },
          )
        }}
      </p>
      <Button as-child variant="outline" class="w-fit max-md:min-h-10">
        <a :href="verifierUrl" download="datagroup-verify.py">
          <Download :size="15" :stroke-width="1.75" aria-hidden="true" />
          {{ t("mcpService.accessConfig.downloadVerifier") }}
        </a>
      </Button>
      <p class="verify-hint">{{ t("mcpService.accessConfig.runHint") }}</p>
      <McpCodeBlock
        :caption="t('mcpService.accessConfig.localTerminal')"
        :text="verification.command"
        :copy-label="t('mcpService.accessConfig.copyCommand')"
        wrap
      />
      <p class="verify-hint">
        <strong class="text-[var(--ink-primary)]">{{
          t("mcpService.accessConfig.resultTitle")
        }}</strong>
        {{
          t(
            probeOnly
              ? "mcpService.accessConfig.probeResult"
              : "mcpService.accessConfig.resultHint",
          )
        }}
      </p>
    </template>
  </div>
</template>

<style scoped>
.verify-hint {
  margin: 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.6;
  overflow-wrap: anywhere;
}
</style>
