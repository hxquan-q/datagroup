<route lang="yaml">
meta:
  activeMenu: /mcp-services
</route>

<script setup lang="ts">
import { computed, shallowRef, watch } from "vue";
import { useRoute } from "vue-router";
import { useQuery, useQueryClient } from "@tanstack/vue-query";
import { toast } from "vue-sonner";
import { useI18n } from "vue-i18n";
import { normalizeError, notifyError } from "~/api/http";
import {
  getMcpPersonalService,
  revokeMcpPersonalConnection,
  type McpPersonalConnection,
  type McpPersonalService,
} from "~/api/mcp-service";
import { mcpDirectoryKeys, mcpPersonalKeys } from "~/api/query-keys";
import type { SectionNavItem } from "~/components/common/SectionNav.vue";
import McpDirectoryStatus from "~/components/mcp-service/McpDirectoryStatus.vue";
import McpPersonalConnect from "~/components/mcp-service/McpPersonalConnect.vue";
import { Button } from "~/components/ui/button";
import { Skeleton } from "~/components/ui/skeleton";
import { confirm } from "~/composables/confirm";
import { mcpDirectoryLocation, mcpPersonalPath } from "~/utils/mcp-directory";

const { t } = useI18n();
const route = useRoute<"/mcp-services/[id].personal">();
const queryClient = useQueryClient();
const serviceId = computed(() => route.params.id);
const tab = computed(() => (route.query.tab === "connect" ? "connect" : "topics"));
const directory = computed(() => mcpDirectoryLocation(route.query));
const sections = computed<SectionNavItem[]>(() => {
  const path = mcpPersonalPath(serviceId.value);
  return [
    {
      key: "topics",
      label: t("mcpService.personal.topics"),
      to: { path, query: { ...route.query, tab: undefined } },
    },
    {
      key: "connect",
      label: t("mcpService.tab.connect"),
      to: { path, query: { ...route.query, tab: "connect" } },
    },
  ];
});

/** Label keys for the grant source values returned by the personal access API. */
const GRANT_SOURCE_LABEL_KEYS: Record<string, string> = {
  USER: "mcpService.personal.grantSources.USER",
  GROUP: "mcpService.personal.grantSources.GROUP",
  ALL_USERS: "mcpService.personal.grantSources.ALL_USERS",
  ADMIN: "mcpService.personal.grantSources.ADMIN",
};

function grantSourceLabel(source: string): string {
  const key = GRANT_SOURCE_LABEL_KEYS[source];
  return key ? t(key) : source;
}

const { data, error, isPending, isFetching, refetch } = useQuery({
  queryKey: computed(() => mcpPersonalKeys.detail(serviceId.value)),
  queryFn: ({ queryKey: [, id], signal }) => getMcpPersonalService(id, signal),
  staleTime: 0,
  refetchOnWindowFocus: true,
  meta: { inlineError: true },
});

function unavailableError(error: unknown) {
  const { status } = normalizeError(error);
  return status === 403 || status === 404;
}

const unavailable = computed(
  () =>
    (error.value !== null && unavailableError(error.value)) ||
    (data.value !== undefined &&
      (data.value.status !== "PUBLISHED" || data.value.topics.length === 0)),
);
const service = computed(() => (unavailable.value ? undefined : data.value));
const title = computed(() => service.value?.name ?? t("mcpService.title"));
const breadcrumbs = computed(() => {
  const catalog = { label: t("mcpService.title"), to: directory.value };
  return service.value ? [catalog, { label: service.value.name }] : [catalog];
});
watch(unavailable, (lostAccess) => {
  if (lostAccess) void queryClient.invalidateQueries({ queryKey: mcpDirectoryKeys.all });
});

const revoking = shallowRef<{ serviceId: string; connectionId: string } | null>(null);
const revokingId = computed(() =>
  revoking.value?.serviceId === serviceId.value ? revoking.value.connectionId : null,
);

async function revoke(connection: McpPersonalConnection) {
  const id = serviceId.value;
  if (revokingId.value !== null) return;
  const accepted = await confirm({
    title: t("mcpService.personal.revokeTitle", { client: connection.client_name }),
    description: t("mcpService.personal.revokeHint"),
    confirmText: t("mcpService.personal.revoke"),
    tone: "danger",
  });
  if (
    !accepted ||
    revokingId.value !== null ||
    id !== serviceId.value ||
    !service.value?.connections.some((item) => item.id === connection.id)
  )
    return;

  const key = mcpPersonalKeys.detail(id);
  const operation = { serviceId: id, connectionId: connection.id };
  revoking.value = operation;
  try {
    await revokeMcpPersonalConnection(id, connection.id);
    await queryClient.cancelQueries({ queryKey: key });
    queryClient.setQueryData<McpPersonalService>(
      key,
      (current) =>
        current && {
          ...current,
          connections: current.connections.filter((item) => item.id !== connection.id),
        },
    );
    toast.success(t("mcpService.personal.revoked"));
    await queryClient.invalidateQueries({ queryKey: key });
  } catch (failure) {
    if (unavailableError(failure)) {
      await queryClient.invalidateQueries({ queryKey: key });
      const current = queryClient.getQueryState(key);
      if (current?.error && unavailableError(current.error)) return;
      const stillConnected = queryClient
        .getQueryData<McpPersonalService>(key)
        ?.connections.some((item) => item.id === connection.id);
      if (stillConnected === false) return;
    }
    notifyError(failure, t("common.operationFailed"));
  } finally {
    if (revoking.value === operation) revoking.value = null;
  }
}
</script>

<template>
  <WorkspaceShell :ready="Boolean(service)" content-class="detail-page-content">
    <template #header>
      <DetailPageShell :breadcrumbs="breadcrumbs" :title="title" focusable-title>
        <template #badges>
          <McpDirectoryStatus v-if="service" :status="service.status" />
        </template>
      </DetailPageShell>
      <div
        v-if="service && error"
        role="alert"
        class="flex flex-wrap items-center gap-2 text-sm text-destructive"
      >
        {{ t("mcpService.configuration.refreshFailed") }}
        <Button type="button" size="sm" variant="outline" :disabled="isFetching" @click="refetch()">
          {{ t("mcpService.accessConfig.retryDetails") }}
        </Button>
      </div>
    </template>
    <template #state>
      <WorkSurface
        v-if="isPending"
        as="div"
        role="status"
        :aria-label="t('mcpService.accessConfig.loadingDetails')"
      >
        <Skeleton class="h-4 w-32" aria-hidden="true" />
        <Skeleton class="h-4 w-2/3 max-w-72" aria-hidden="true" />
      </WorkSurface>
      <WorkSurface v-else as="div">
        <CollectionFeedback
          kind="error"
          announce
          :title="
            t(
              unavailable
                ? 'mcpService.personal.unavailable'
                : 'mcpService.accessConfig.loadFailed',
            )
          "
          :description="
            t(
              unavailable
                ? 'mcpService.personal.unavailableHint'
                : 'mcpService.accessConfig.loadFailedHint',
            )
          "
        >
          <Button v-if="unavailable" as-child variant="outline">
            <RouterLink :to="directory">
              {{ t("mcpService.accessConfig.backToServices") }}
            </RouterLink>
          </Button>
          <Button v-else type="button" variant="outline" :disabled="isFetching" @click="refetch()">
            {{ t("mcpService.accessConfig.retryDetails") }}
          </Button>
        </CollectionFeedback>
      </WorkSurface>
    </template>
    <template #navigation>
      <SectionNav :items="sections" :active="tab" :label="t('mcpService.personal.sections')" />
    </template>
    <McpPersonalConnect
      v-if="service && tab === 'connect'"
      :key="service.id"
      :service="service"
      :refreshing="isFetching"
      :revoking-id="revokingId"
      @refresh="refetch()"
      @revoke="revoke"
    />
    <WorkSurface v-else-if="service">
      <el-table
        :data="service.topics"
        row-key="id"
        class="console-list-table w-full"
        :aria-label="t('mcpService.personal.topics')"
      >
        <el-table-column :label="t('mcpService.personal.topicName')" min-width="180">
          <template #default="{ row }"><ListCellText :value="row.name" /></template>
        </el-table-column>
        <el-table-column :label="t('mcpService.personal.dataSource')" min-width="180">
          <template #default="{ row }"><ListCellText :value="row.data_source_name" /></template>
        </el-table-column>
        <el-table-column :label="t('mcpService.personal.grantSource')" min-width="180">
          <template #default="{ row }">
            <span v-for="(source, index) in row.grant_sources" :key="source" class="inline-block">
              <span v-if="index" aria-hidden="true" class="mx-2 text-[var(--ink-muted)]">·</span>
              <span>{{ grantSourceLabel(source) }}</span>
            </span>
          </template>
        </el-table-column>
      </el-table>
    </WorkSurface>
  </WorkspaceShell>
</template>
