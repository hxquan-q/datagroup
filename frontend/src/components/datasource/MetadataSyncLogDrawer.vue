<script setup lang="ts">
import { computed, onScopeDispose, ref, watch } from "vue";
import { useQuery, useQueryClient } from "@tanstack/vue-query";
import { LoaderCircle } from "@lucide/vue";
import { Button } from "~/components/ui/button";
import {
  Sheet,
  SheetContent,
  SheetDescription,
  SheetHeader,
  SheetTitle,
} from "~/components/ui/sheet";
import { confirm } from "~/composables/confirm";
import { useI18n } from "vue-i18n";
import { listMetadataSyncLogs, triggerMetadataSync } from "~/api/metadata-sync";
import { datasourceKeys, metadataSyncKeys, relationColumnKeys } from "~/api/query-keys";
import { formatDateTime } from "~/composables/datetime";
import { normalizeError, resolveErrorMessage } from "~/api/error";
import { notifyError } from "~/api/http";
import type { StatusTone } from "~/components/common/StatusBadge.vue";
import Empty from "~/components/ui/empty/Empty.vue";
import EmptyDescription from "~/components/ui/empty/EmptyDescription.vue";
import EmptyHeader from "~/components/ui/empty/EmptyHeader.vue";

const props = defineProps<{
  modelValue: boolean;
  datasourceId: string;
}>();

const emit = defineEmits<{
  "update:modelValue": [value: boolean];
}>();

const { t } = useI18n();
const queryClient = useQueryClient();

const visible = ref(false);
const page = ref(1);
const pageSize = 10;
const total = ref(0);
const syncing = ref(false);
let opener: HTMLElement | null;
let drawerRevision = 0;
let disposed = false;
onScopeDispose(() => (disposed = true));

const logKey = computed(() => metadataSyncKeys.page(props.datasourceId, page.value, pageSize));
const logsQuery = useQuery({
  queryKey: logKey,
  enabled: visible,
  queryFn: ({ queryKey: [, sourceId, number, size], signal }) =>
    listMetadataSyncLogs(sourceId, number, size, signal),
  staleTime: 0,
  retry: false,
});
const logs = computed(() => logsQuery.data.value?.data ?? []);
const loading = computed(() => logsQuery.isFetching.value);
const errorMessage = computed(() =>
  logsQuery.isError.value
    ? resolveErrorMessage(normalizeError(logsQuery.error.value), t("common.loadFailed"))
    : "",
);
watch(
  () => logsQuery.data.value?.total,
  (count) => {
    if (count !== undefined) total.value = count;
  },
);

watch(
  () => props.datasourceId,
  () => {
    drawerRevision++;
    page.value = 1;
    total.value = 0;
  },
  { flush: "sync" },
);
watch(
  () => props.modelValue,
  (open) => {
    if (open && !visible.value) {
      opener = document.activeElement instanceof HTMLElement ? document.activeElement : null;
      page.value = 1;
    }
    visible.value = open;
  },
  // The table page can open with the drawer showing, from a ?syncLog=1 link.
  { immediate: true },
);
watch(
  visible,
  (open) => {
    drawerRevision++;
    if (!open) void queryClient.cancelQueries({ queryKey: logKey.value, exact: true });
  },
  { flush: "sync" },
);

function handleClose() {
  visible.value = false;
  emit("update:modelValue", false);
}

async function handleSyncNow() {
  if (!visible.value || syncing.value) return;
  const sourceId = props.datasourceId;
  const revision = drawerRevision;
  const ownsDrawer = () => !disposed && visible.value && drawerRevision === revision;
  const confirmed = await confirm({
    title: t("metadataSync.syncNow"),
    description: t("metadataSync.syncConfirm"),
    confirmText: t("metadataSync.syncNow"),
  });
  if (!confirmed || !ownsDrawer() || syncing.value) return;
  syncing.value = true;
  try {
    const result = await triggerMetadataSync(sourceId);
    if (result.status !== "FAILED") {
      void queryClient.invalidateQueries({ queryKey: datasourceKeys.detail(sourceId) });
      void queryClient.invalidateQueries({ queryKey: relationColumnKeys.all });
    }
    if (ownsDrawer()) page.value = 1;
    void queryClient.invalidateQueries({ queryKey: metadataSyncKeys.logs(sourceId) });
  } catch (error) {
    if (ownsDrawer()) notifyError(error, t("metadataSync.syncFailed"));
  } finally {
    syncing.value = false;
  }
}

function statusTone(status: string): StatusTone {
  switch (status) {
    case "CHANGED":
      return "warning";
    case "UNCHANGED":
      return "success";
    case "PARTIAL":
      return "danger";
    case "FAILED":
      return "danger";
    default:
      return "neutral";
  }
}

function changeTypeLabel(changeType: string): string {
  return t(`metadataSync.changeType.${changeType}`, changeType);
}
</script>

<template>
  <Sheet :open="visible" @update:open="!$event && handleClose()">
    <SheetContent @close-auto-focus.prevent="opener?.focus()">
      <SheetHeader>
        <div class="flex flex-wrap items-center justify-between gap-2">
          <SheetTitle>{{ t("metadataSync.title") }}</SheetTitle>
          <Button type="button" size="sm" :disabled="syncing" @click="handleSyncNow">
            <LoaderCircle
              v-if="syncing"
              class="animate-spin motion-reduce:animate-none"
              aria-hidden="true"
            />
            {{ t("metadataSync.syncNow") }}
          </Button>
        </div>
        <SheetDescription>{{ t("metadataSync.description") }}</SheetDescription>
      </SheetHeader>
      <div v-loading="loading" class="min-h-0 flex-1 space-y-4 overflow-y-auto px-6 pb-6">
        <div v-if="errorMessage && !loading" class="space-y-2 py-2">
          <p role="alert" class="text-sm text-[var(--ep-color-danger)]">{{ errorMessage }}</p>
          <Button type="button" variant="outline" size="sm" @click="logsQuery.refetch()">
            {{ t("common.refresh") }}
          </Button>
        </div>
        <Empty v-else-if="!loading && logs.length === 0" class="py-6">
          <EmptyHeader>
            <EmptyDescription>{{ t("metadataSync.empty") }}</EmptyDescription>
          </EmptyHeader>
        </Empty>
        <div v-for="log in logs" :key="log.id" class="sync-log-entry">
          <div class="sync-log-header">
            <StatusBadge :tone="statusTone(log.status)">{{
              t(`metadataSync.status.${log.status}`, log.status)
            }}</StatusBadge>
            <span class="sync-log-time">{{ formatDateTime(log.created_at) }}</span>
            <span class="sync-log-meta">{{
              t("metadataSync.duration", { ms: log.duration_ms })
            }}</span>
            <span v-if="log.change_count > 0" class="sync-log-meta">{{
              t("metadataSync.changeCount", { count: log.change_count })
            }}</span>
          </div>
          <div v-if="log.error_message" class="sync-log-error">{{ log.error_message }}</div>
          <el-table
            v-if="log.changes && log.changes.length > 0"
            :data="log.changes"
            size="small"
            class="console-responsive-table console-list-table sync-log-changes"
          >
            <el-table-column prop="table_name" :label="t('metadataSync.table')" min-width="140">
              <template #default="{ row }"><ListCellText :value="row.table_name" /></template>
            </el-table-column>
            <el-table-column :label="t('metadataSync.change')" min-width="150">
              <template #default="{ row }">
                {{ changeTypeLabel(row.change_type) }}
              </template>
            </el-table-column>
            <el-table-column prop="detail" :label="t('metadataSync.detail')" min-width="180">
              <template #default="{ row }"><ListCellText :value="row.detail" /></template>
            </el-table-column>
          </el-table>
        </div>
        <el-pagination
          v-if="total > pageSize"
          layout="prev, pager, next"
          :total="total"
          :page-size="pageSize"
          :current-page="page"
          class="justify-end"
          @current-change="page = $event"
        />
      </div>
    </SheetContent>
  </Sheet>
</template>

<style scoped>
.sync-log-entry {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 14px 16px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-card);
  background: var(--surface-default);
  box-shadow: var(--shadow-card);
}

.sync-log-header {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.sync-log-time {
  color: var(--ink-heading);
  font-family: var(--font-mono);
  font-size: var(--font-size-body);
  font-variant-numeric: tabular-nums;
  font-weight: 600;
}

.sync-log-meta {
  font-size: var(--font-size-support);
  color: var(--ink-secondary);
}

.sync-log-error {
  padding: 8px 12px;
  border-radius: var(--radius-control);
  border-inline-start: 3px solid var(--status-danger);
  background: color-mix(in srgb, var(--status-danger) 8%, var(--surface-default));
  color: var(--status-danger);
  font-size: var(--font-size-support);
  word-break: break-all;
}
</style>
