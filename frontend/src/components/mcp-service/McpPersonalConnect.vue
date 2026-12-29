<script setup lang="ts">
import { computed, ref } from "vue";
import { useI18n } from "vue-i18n";
import { ArrowUpRight, CircleAlert, LoaderCircle } from "@lucide/vue";
import type { McpPersonalConnection, McpPersonalService } from "~/api/mcp-service";
import { formatDateTime } from "~/composables/datetime";
import { Alert, AlertDescription, AlertTitle } from "~/components/ui/alert";
import { Button } from "~/components/ui/button";
import { clients, personalClientSetup } from "./clientConnection";
import McpCodeBlock from "./McpCodeBlock.vue";

const props = defineProps<{
  service: McpPersonalService;
  refreshing: boolean;
  revokingId: string | null;
}>();
const emit = defineEmits<{
  refresh: [];
  revoke: [connection: McpPersonalConnection];
}>();

const { t } = useI18n();
const selected = ref("codex");
const clientTabs = [
  { key: "codex", label: "Codex" },
  { key: "cursor", label: "Cursor" },
] as const;
const client = computed(() => (selected.value === "cursor" ? clientTabs[1] : clientTabs[0]));
const setup = computed(() => personalClientSetup(props.service.code, props.service.endpoint_url));
const docs = computed(() => clients.find((entry) => entry.key === client.value.key)?.docs);
</script>

<template>
  <WorkSurface>
    <PageSection
      :title="t('mcpService.personal.endpoint')"
      :description="setup ? t('mcpService.personal.endpointHint') : undefined"
    >
      <div v-if="setup" class="grid gap-3">
        <div
          class="flex min-w-0 items-center gap-2 rounded-control border border-[var(--stroke-default)] bg-[var(--surface-subtle)] px-3 py-2"
        >
          <code class="min-w-0 flex-1 break-all text-xs">{{ setup.url }}</code>
          <CopyButton :text="setup.url" :label="t('mcpService.personal.copyEndpoint')" />
        </div>
        <SegmentedTabs
          v-model="selected"
          :tabs="clientTabs"
          :aria-label="t('mcpService.personal.clientConfig')"
        />
        <div role="tabpanel" :aria-label="client.label" class="grid min-w-0 gap-3">
          <template v-if="client.key === 'codex'">
            <McpCodeBlock
              caption="~/.codex/config.toml"
              :text="setup.codex.config"
              :copy-label="t('mcpService.accessConfig.copyConfig')"
            />
            <p class="m-0 text-sm text-[var(--ink-secondary)]">
              {{ t("mcpService.personal.codexConfigHint") }}
            </p>
            <McpCodeBlock
              :caption="t('mcpService.connect.terminal')"
              :text="setup.codex.loginCommand"
              :copy-label="t('mcpService.accessConfig.copyCommand')"
            />
            <p class="m-0 text-sm text-[var(--ink-secondary)]">
              {{ t("mcpService.personal.codexAuthorize") }}
            </p>
          </template>
          <template v-else>
            <McpCodeBlock
              caption="~/.cursor/mcp.json"
              :text="setup.cursor.config"
              :copy-label="t('mcpService.accessConfig.copyConfig')"
            />
            <p class="m-0 text-sm text-[var(--ink-secondary)]">
              {{ t("mcpService.personal.cursorAuthorize") }}
            </p>
            <Button as-child variant="outline" class="w-fit">
              <a :href="setup.cursor.installLink">
                {{ t("mcpService.personal.openCursor") }}
                <ArrowUpRight :size="16" :stroke-width="1.75" aria-hidden="true" />
              </a>
            </Button>
          </template>
          <a
            v-if="docs"
            class="surface-link w-fit"
            :href="docs"
            target="_blank"
            rel="noopener noreferrer"
          >
            {{ t("mcpService.accessConfig.clientDocs", { client: client.label }) }}
            <ArrowUpRight :size="14" :stroke-width="1.75" aria-hidden="true" />
          </a>
        </div>
      </div>
      <Alert v-else>
        <CircleAlert :size="16" :stroke-width="1.75" aria-hidden="true" />
        <AlertTitle>{{ t("mcpService.personal.httpsUnavailable") }}</AlertTitle>
        <AlertDescription>{{ t("mcpService.personal.httpsUnavailableHint") }}</AlertDescription>
      </Alert>
    </PageSection>
    <PageSection :title="t('mcpService.personal.connections')">
      <template #actions>
        <Button
          type="button"
          variant="outline"
          :disabled="refreshing || revokingId !== null"
          @click="emit('refresh')"
        >
          {{ t("mcpService.personal.refreshConnections") }}
        </Button>
      </template>
      <p v-if="!service.connections.length" class="m-0 text-sm text-[var(--ink-secondary)]">
        {{ t("mcpService.personal.noConnections") }}
      </p>
      <el-table v-else :data="service.connections" row-key="id" class="console-list-table w-full">
        <el-table-column :label="t('mcpService.personal.clientName')" min-width="180">
          <template #default="{ row }"><ListCellText :value="row.client_name" /></template>
        </el-table-column>
        <el-table-column :label="t('mcpService.personal.authorizedAt')" min-width="154">
          <template #default="{ row }">{{ formatDateTime(row.created_at) }}</template>
        </el-table-column>
        <el-table-column :label="t('common.actions')" align="right" width="132">
          <template #default="{ row }">
            <Button
              type="button"
              variant="ghost"
              size="sm"
              class="text-destructive"
              :aria-label="t('mcpService.personal.revokeTitle', { client: row.client_name })"
              :disabled="revokingId !== null || refreshing"
              @click="emit('revoke', row as McpPersonalConnection)"
            >
              <LoaderCircle
                v-if="revokingId === row.id"
                :size="14"
                class="animate-spin"
                aria-hidden="true"
              />
              {{ t("mcpService.personal.revoke") }}
            </Button>
          </template>
        </el-table-column>
      </el-table>
    </PageSection>
  </WorkSurface>
</template>
