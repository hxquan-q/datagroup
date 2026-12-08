<script setup lang="ts">
import { ref, watch } from "vue";
import { useQueryClient } from "@tanstack/vue-query";
import { ElMessageBox } from "element-plus";
import { useI18n } from "vue-i18n";
import {
  listMetadataSyncLogs,
  triggerMetadataSync,
  type MetadataSyncLogVO,
} from "~/api/metadata-sync";
import { datasourceKeys, relationColumnKeys } from "~/api/query-keys";
import { formatDateTime } from "~/composables/datetime";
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
const loading = ref(false);
const logs = ref<MetadataSyncLogVO[]>([]);
const page = ref(1);
const pageSize = ref(10);
const total = ref(0);
const syncing = ref(false);

watch(
  () => props.modelValue,
  (value) => {
    visible.value = value;
    if (value) {
      page.value = 1;
      loadLogs();
    }
  },
  // The table page can open with the drawer showing, from a ?syncLog=1 link.
  { immediate: true },
);

function handleClose() {
  emit("update:modelValue", false);
}

async function loadLogs() {
  loading.value = true;
  try {
    const resp = await listMetadataSyncLogs(props.datasourceId, page.value, pageSize.value);
    logs.value = resp.data ?? [];
    total.value = resp.total ?? 0;
  } catch (error) {
    notifyError(error, t("common.loadFailed"));
  } finally {
    loading.value = false;
  }
}

async function handleSyncNow() {
  const confirmed = await ElMessageBox.confirm(
    t("metadataSync.syncConfirm"),
    t("metadataSync.syncNow"),
    {
      type: "warning",
      confirmButtonText: t("metadataSync.syncNow"),
      cancelButtonText: t("common.cancel"),
    },
  ).then(
    () => true,
    () => false,
  );
  if (!confirmed) return;
  syncing.value = true;
  try {
    const result = await triggerMetadataSync(props.datasourceId);
    if (result.status !== "FAILED") {
      void queryClient.invalidateQueries({ queryKey: datasourceKeys.detail(props.datasourceId) });
      void queryClient.invalidateQueries({ queryKey: relationColumnKeys.all });
    }
    page.value = 1;
    await loadLogs();
  } catch (error) {
    notifyError(error, t("metadataSync.syncFailed"));
  } finally {
    syncing.value = false;
  }
}

function handlePageChange(next: number) {
  page.value = next;
  loadLogs();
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
  <el-drawer v-model="visible" size="min(720px, 100vw)" @close="handleClose">
    <template #header="{ titleId, titleClass }">
      <div class="drawer-header">
        <span :id="titleId" :class="titleClass">{{ t("metadataSync.title") }}</span>
        <el-button type="primary" size="small" :loading="syncing" @click="handleSyncNow">
          {{ t("metadataSync.syncNow") }}
        </el-button>
      </div>
    </template>
    <div v-loading="loading" class="flex flex-col gap-4">
      <p class="text-xs leading-5 text-[var(--ep-text-color-secondary)]">
        {{ t("metadataSync.description") }}
      </p>
      <Empty v-if="!loading && logs.length === 0" class="py-6">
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
        @current-change="handlePageChange"
      />
    </div>
  </el-drawer>
</template>

<style scoped>
.drawer-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  width: 100%;
  padding-right: 32px;
}

.sync-log-entry {
  border: 1px solid var(--ep-border-color-lighter);
  border-radius: var(--radius-panel);
  padding: 12px 16px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.sync-log-header {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.sync-log-time {
  font-size: var(--font-size-body);
  color: var(--ep-text-color-primary);
}

.sync-log-meta {
  font-size: 12px;
  color: var(--ep-text-color-secondary);
}

.sync-log-error {
  font-size: 12px;
  color: var(--ep-color-danger);
  word-break: break-all;
}
</style>
