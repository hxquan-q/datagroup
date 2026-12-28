<script setup lang="ts">
import { MCP_OVERVIEW_ANCHORS } from "./mcp-overview-destinations";
import { computed, onBeforeUnmount, ref, shallowRef, watch } from "vue";
import { useQueryClient } from "@tanstack/vue-query";
import { useI18n } from "vue-i18n";
import { AlertDialogCancel } from "reka-ui";
import { toast } from "vue-sonner";
import {
  getMcpService,
  getMcpServiceSnapshots,
  rollbackMcpService,
  type McpServiceSnapshotVO,
  type McpServiceVO,
} from "~/api/mcp-service";
import { mcpReleaseKeys } from "~/api/query-keys";
import { normalizeError, resolveErrorMessage } from "~/api/error";
import {
  AlertDialog,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "~/components/ui/alert-dialog";
import { Button } from "~/components/ui/button";
import { formatDateTime, useRelativeDay } from "~/composables/datetime";
import { releaseSummaryText } from "~/composables/useServiceRelease";

const props = defineProps<{
  serviceId: string;
  service: McpServiceVO | null;
  snapshots: McpServiceSnapshotVO[];
  loading: boolean;
  loadFailed: boolean;
  publishing: boolean;
  /** Whether the viewer may restore a version; the backend still enforces it. */
  editable?: boolean;
}>();
const emit = defineEmits<{ restored: []; refreshed: [] }>();
const { t } = useI18n();
const relativeDay = useRelativeDay();
const queries = useQueryClient();

const PAGE_SIZE = 10;
const page = ref(1);
const choice = shallowRef<McpServiceSnapshotVO | null>(null);
const trigger = shallowRef<HTMLElement | null>(null);
const freshService = shallowRef<McpServiceVO | null>(null);
const pending = ref<"restore" | "refresh" | null>(null);
const failure = ref("");
const refreshRequired = ref(false);
let alive = true;

onBeforeUnmount(() => {
  alive = false;
});
watch(
  () => props.serviceId,
  () => {
    page.value = 1;
    choice.value = null;
    freshService.value = null;
    pending.value = null;
    failure.value = "";
    refreshRequired.value = false;
  },
  { flush: "sync" },
);
watch(
  () => props.service,
  () => {
    freshService.value = null;
  },
);

const serviceState = computed(() => freshService.value ?? props.service);
const versionCounts = computed(() => {
  const counts = new Map<number, number>();
  for (const snapshot of props.snapshots) {
    counts.set(snapshot.version_number, (counts.get(snapshot.version_number) ?? 0) + 1);
  }
  return counts;
});
const hasDuplicates = computed(() => [...versionCounts.value.values()].some((count) => count > 1));
const isDuplicate = (snapshot: McpServiceSnapshotVO) =>
  (versionCounts.value.get(snapshot.version_number) ?? 0) > 1;

function isActive(snapshot: McpServiceSnapshotVO) {
  const service = serviceState.value;
  if (!service) return false;
  if (service.active_version_id) return snapshot.id === service.active_version_id;
  // A number identifies the active entry only if it is unique in this history.
  return (
    service.active_version_number === snapshot.version_number &&
    versionCounts.value.get(snapshot.version_number) === 1
  );
}

const candidate = computed(() =>
  choice.value
    ? props.snapshots.find(
        (row) => row.id === choice.value?.id && row.version_number === choice.value?.version_number,
      )
    : undefined,
);
const blocked = computed(
  () => refreshRequired.value || !candidate.value || isActive(candidate.value),
);

function select(snapshot: McpServiceSnapshotVO, event: MouseEvent) {
  if (pending.value || props.publishing || isActive(snapshot)) return;
  trigger.value = event.currentTarget instanceof HTMLElement ? event.currentTarget : null;
  choice.value = snapshot;
  failure.value = "";
  refreshRequired.value = false;
}

function close(open: boolean) {
  if (open || pending.value) return;
  choice.value = null;
  failure.value = "";
  refreshRequired.value = false;
}

function restoreFocus(event: Event) {
  if (trigger.value?.isConnected) {
    event.preventDefault();
    trigger.value.focus();
  }
  trigger.value = null;
}

const summaryText = (snapshot: McpServiceSnapshotVO) =>
  releaseSummaryText(snapshot.change_summary, t);

const totalPages = computed(() => Math.max(1, Math.ceil(props.snapshots.length / PAGE_SIZE)));
const pagedSnapshots = computed(() =>
  props.snapshots.slice((page.value - 1) * PAGE_SIZE, page.value * PAGE_SIZE),
);
const pageFrom = computed(() => (page.value - 1) * PAGE_SIZE + 1);
const pageTo = computed(() => Math.min(page.value * PAGE_SIZE, props.snapshots.length));
watch(
  () => props.snapshots[0]?.id,
  (topId, previousTop) => {
    if (topId !== previousTop) page.value = 1;
  },
);
watch(totalPages, (pages) => {
  if (page.value > pages) page.value = pages;
});

const current = (serviceId: string, target: McpServiceSnapshotVO | null) =>
  alive && props.serviceId === serviceId && choice.value === target;

async function refreshHistory() {
  if (pending.value) return;
  const serviceId = props.serviceId;
  const target = choice.value;
  pending.value = "refresh";
  failure.value = "";
  try {
    const key = mcpReleaseKeys.snapshots(serviceId);
    await queries.cancelQueries({ queryKey: key, exact: true });
    if (!current(serviceId, target)) return;
    const [rows, service] = await Promise.all([
      getMcpServiceSnapshots(serviceId),
      getMcpService(serviceId),
    ]);
    if (!current(serviceId, target)) return;
    freshService.value = service;
    queries.setQueryData(key, rows);
    refreshRequired.value = false;
    emit("refreshed");
  } catch (error) {
    if (current(serviceId, target)) {
      failure.value = resolveErrorMessage(normalizeError(error), t("common.loadFailed"));
    }
  } finally {
    if (current(serviceId, target)) pending.value = null;
  }
}

async function restore() {
  const serviceId = props.serviceId;
  const selected = choice.value;
  if (!selected || blocked.value || pending.value || props.publishing) return;
  pending.value = "restore";
  failure.value = "";
  try {
    await rollbackMcpService(serviceId, {
      target_version_number: selected.version_number,
      target_snapshot_id: selected.id,
    });
    if (!current(serviceId, selected)) return;
    pending.value = null;
    freshService.value = null;
    close(false);
    toast.success(t("mcpService.rollbackSuccess"));
    emit("restored");
  } catch (error) {
    if (!current(serviceId, selected)) return;
    const apiError = normalizeError(error);
    failure.value = resolveErrorMessage(apiError, t("common.operationFailed"));
    refreshRequired.value =
      apiError.status === 409 ||
      apiError.status === 404 ||
      apiError.status >= 500 ||
      apiError.kind === "timeout" ||
      apiError.kind === "network";
  } finally {
    if (current(serviceId, selected)) pending.value = null;
  }
}
</script>

<template>
  <WorkSurface
    :id="MCP_OVERVIEW_ANCHORS.history"
    density="compact"
    :title="t('mcpService.release.historyTitle')"
  >
    <div v-if="loading" v-loading="true" class="min-h-20" />
    <div v-else-if="loadFailed" class="flex flex-wrap items-center justify-between gap-3">
      <p class="text-sm text-(--ink-secondary)">{{ failure || t("common.loadFailed") }}</p>
      <Button variant="outline" size="sm" :disabled="!!pending" @click="refreshHistory">
        {{ t("mcpService.release.historyRefresh") }}
      </Button>
    </div>
    <p v-else-if="!snapshots.length" class="text-sm text-(--ink-secondary)">
      {{ t("mcpService.emptyVersionHistory") }}
    </p>
    <template v-else>
      <p v-if="hasDuplicates" class="text-sm text-(--ink-secondary)">
        {{ t("mcpService.release.historyDuplicate") }}
      </p>
      <ul class="m-0 list-none divide-y divide-(--stroke-default) p-0">
        <li
          v-for="snapshot in pagedSnapshots"
          :key="snapshot.id"
          class="grid min-h-20 grid-cols-[minmax(0,1fr)_auto] items-start gap-x-2 gap-y-1 rounded-lg px-2 py-2 transition-colors hover:bg-(--surface-subtle) sm:items-center sm:gap-x-4"
          :data-snapshot-id="snapshot.id"
        >
          <div class="min-w-0">
            <div class="flex flex-wrap items-baseline gap-x-2 gap-y-1">
              <span class="font-mono text-sm font-semibold tabular-nums text-(--ink-heading)">
                v{{ snapshot.version_number }}
              </span>
              <StatusBadge v-if="isActive(snapshot)" tone="success">
                {{ t("mcpService.release.historyActive") }}
              </StatusBadge>
              <time
                v-if="snapshot.created_at"
                :datetime="snapshot.created_at"
                :title="formatDateTime(snapshot.created_at)"
                class="text-xs text-(--ink-secondary)"
              >
                {{ relativeDay(snapshot.created_at) }}
              </time>
              <span
                v-if="snapshot.publisher_name"
                class="text-xs text-(--ink-secondary)"
                data-release-publisher
              >
                {{
                  t("mcpService.release.historyPublisher", {
                    name: snapshot.publisher_name || "—",
                  })
                }}
              </span>
            </div>
            <p
              v-if="summaryText(snapshot)"
              class="m-0 mt-1 [overflow-wrap:anywhere] text-xs text-(--ink-primary)"
              data-release-summary
            >
              {{ summaryText(snapshot) }}
            </p>
            <p
              v-if="snapshot.release_note"
              class="m-0 [overflow-wrap:anywhere] text-sm text-(--ink-secondary)"
            >
              {{ snapshot.release_note }}
            </p>
            <div
              v-if="isDuplicate(snapshot)"
              class="mt-1 font-mono text-xs break-all text-(--ink-secondary)"
            >
              {{ t("mcpService.release.historySnapshotId") }}: {{ snapshot.id }}
            </div>
          </div>
          <Button
            v-if="!isActive(snapshot) && editable !== false"
            variant="ghost"
            size="sm"
            class="min-h-11 text-(--brand-link) sm:min-h-7"
            :disabled="!service || publishing || !!pending"
            :aria-label="
              t('mcpService.release.historyRestoreLabel', {
                version: snapshot.version_number,
                id: snapshot.id,
              })
            "
            @click="select(snapshot, $event)"
          >
            {{ t("common.rollback") }}
          </Button>
        </li>
      </ul>
      <div v-if="totalPages > 1" class="release-history-pager">
        <span class="text-xs text-(--ink-secondary)">
          {{
            t("mcpService.release.historyPageRange", {
              from: pageFrom,
              to: pageTo,
              total: snapshots.length,
            })
          }}
        </span>
        <div class="flex items-center gap-2">
          <Button variant="outline" size="sm" :disabled="page <= 1" @click="page -= 1">
            {{ t("mcpService.release.historyPrevPage") }}
          </Button>
          <Button variant="outline" size="sm" :disabled="page >= totalPages" @click="page += 1">
            {{ t("mcpService.release.historyNextPage") }}
          </Button>
        </div>
      </div>
      <p class="text-sm text-(--ink-secondary)">{{ t("mcpService.release.rollbackNote") }}</p>
    </template>
  </WorkSurface>

  <AlertDialog :open="!!choice" @update:open="close">
    <AlertDialogContent
      class="max-h-[calc(100dvh-2rem)] overflow-y-auto"
      @close-auto-focus="restoreFocus"
    >
      <template v-if="choice">
        <AlertDialogHeader>
          <AlertDialogTitle>
            {{ t("mcpService.release.historyRestoreTitle", { version: choice.version_number }) }}
          </AlertDialogTitle>
          <AlertDialogDescription>
            {{
              t(
                serviceState?.status === "DISABLED"
                  ? "mcpService.release.historyRestoreDisabled"
                  : "mcpService.release.historyRestoreDescription",
              )
            }}
          </AlertDialogDescription>
        </AlertDialogHeader>

        <dl class="grid grid-cols-[auto_minmax(0,1fr)] gap-x-3 gap-y-2 text-sm">
          <dt class="text-(--ink-secondary)">{{ t("mcpService.release.publishedAt") }}</dt>
          <dd class="m-0">{{ choice.created_at ? formatDateTime(choice.created_at) : "—" }}</dd>
          <dt class="text-(--ink-secondary)">{{ t("mcpService.release.publisher") }}</dt>
          <dd class="m-0">{{ choice.publisher_name || "—" }}</dd>
          <template v-if="summaryText(choice)">
            <dt class="text-(--ink-secondary)">{{ t("mcpService.release.summary") }}</dt>
            <dd class="m-0 [overflow-wrap:anywhere]">{{ summaryText(choice) }}</dd>
          </template>
          <dt class="text-(--ink-secondary)">{{ t("mcpService.release.historySnapshotId") }}</dt>
          <dd class="m-0 font-mono text-xs break-all">{{ choice.id }}</dd>
          <dt class="text-(--ink-secondary)">{{ t("mcpService.releaseNote") }}</dt>
          <dd class="m-0 [overflow-wrap:anywhere]">
            {{ choice.release_note || "—" }}
          </dd>
        </dl>

        <div
          v-if="
            failure || refreshRequired || pending === 'refresh' || !candidate || isActive(candidate)
          "
          class="space-y-2"
          role="alert"
        >
          <p v-if="failure" class="m-0 text-sm text-(--status-danger)">{{ failure }}</p>
          <p v-if="!candidate" class="m-0 text-sm text-(--ink-secondary)">
            {{ t("mcpService.release.historyMissing") }}
          </p>
          <p v-else-if="isActive(candidate)" class="m-0 text-sm text-(--ink-secondary)">
            {{ t("mcpService.release.historyNowActive") }}
          </p>
          <p v-else-if="refreshRequired" class="m-0 text-sm text-(--ink-secondary)">
            {{ t("mcpService.release.historyRefreshBeforeRetry") }}
          </p>
          <Button variant="outline" size="sm" :disabled="!!pending" @click="refreshHistory">
            {{
              pending === "refresh"
                ? t("mcpService.release.historyRefreshing")
                : t("mcpService.release.historyRefresh")
            }}
          </Button>
        </div>

        <AlertDialogFooter>
          <AlertDialogCancel as-child>
            <Button variant="outline" :disabled="!!pending">{{ t("common.cancel") }}</Button>
          </AlertDialogCancel>
          <Button :disabled="blocked || !!pending || publishing" @click="restore">
            {{
              pending === "restore"
                ? t("mcpService.release.historyRestoring")
                : t("mcpService.release.historyRestoreAction")
            }}
          </Button>
        </AlertDialogFooter>
      </template>
    </AlertDialogContent>
  </AlertDialog>
</template>

<style scoped>
.release-history-pager {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px 12px;
}
</style>
