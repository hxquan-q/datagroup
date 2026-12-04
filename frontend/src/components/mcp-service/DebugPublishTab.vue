<script setup lang="ts">
import { ref, onMounted, watch } from "vue";
import { useI18n } from "vue-i18n";
import { ElMessage, ElMessageBox } from "element-plus";
import { RotateCw as RefreshRight } from "@lucide/vue";
import { notifyError } from "~/api/http";
import type { McpServiceSnapshotVO, McpServiceVO } from "~/api/mcp-service";
import { getMcpServiceSnapshots, rollbackMcpService } from "~/api/mcp-service";
import { formatDateTime } from "~/composables/datetime";

const props = defineProps<{
  serviceId: string;
  service: McpServiceVO | null;
}>();

const emit = defineEmits<{
  (e: "refresh"): void;
}>();

const { t } = useI18n();

const loading = ref(false);
const rollingBack = ref(false);
const snapshots = ref<McpServiceSnapshotVO[]>([]);

const loadSnapshots = async () => {
  if (!props.serviceId) return;
  try {
    loading.value = true;
    snapshots.value = await getMcpServiceSnapshots(props.serviceId);
  } catch (error) {
    console.error("Failed to load version history:", error);
    notifyError(error, t("common.loadFailed"));
  } finally {
    loading.value = false;
  }
};

const handleRollback = async (snapshot: McpServiceSnapshotVO) => {
  try {
    await ElMessageBox.confirm(
      t("mcpService.rollbackConfirmMsg", { version: snapshot.version_number }),
      t("mcpService.rollbackConfirmTitle"),
      {
        confirmButtonText: t("common.rollback"),
        cancelButtonText: t("common.cancel"),
        type: "warning",
      },
    );

    rollingBack.value = true;
    await rollbackMcpService(props.serviceId, {
      target_version_number: snapshot.version_number,
    });
    ElMessage.success(t("mcpService.rollbackSuccess"));
    emit("refresh");
    await loadSnapshots();
  } catch (error: any) {
    console.error("Failed to rollback:", error);
    notifyError(error, t("common.operationFailed"));
  } finally {
    rollingBack.value = false;
  }
};

onMounted(() => {
  loadSnapshots();
});

watch(
  () => props.serviceId,
  () => {
    loadSnapshots();
  },
);

// Reloads the version history when the active version changes, such as after a rollback.
watch(
  () => props.service?.active_version_number,
  () => {
    loadSnapshots();
  },
);
</script>

<template>
  <DataTableShell :loading="loading" compact>
    <el-table
      :data="snapshots"
      size="default"
      class="console-responsive-table console-list-table w-full"
      :empty-text="t('mcpService.emptyVersionHistory')"
    >
      <el-table-column prop="version_number" :label="t('mcpService.versionNumber')" width="136">
        <template #default="{ row }">
          <div class="flex items-center gap-2">
            <span class="font-mono text-xs font-semibold">v{{ row.version_number }}</span>
            <StatusBadge
              v-if="row.version_number === service?.active_version_number"
              tone="success"
              dot
            >
              {{ t("mcpService.activeTag") }}
            </StatusBadge>
          </div>
        </template>
      </el-table-column>

      <el-table-column prop="release_note" :label="t('mcpService.releaseNote')" min-width="240">
        <template #default="{ row }">
          <ListCellText :value="row.release_note" />
        </template>
      </el-table-column>

      <el-table-column prop="created_at" :label="t('common.updatedAt')" width="180">
        <template #default="{ row }">
          <ListCellText :value="row.created_at ? formatDateTime(row.created_at) : null" />
        </template>
      </el-table-column>

      <!-- @vue-generic {McpServiceSnapshotVO} -->
      <el-table-column
        class-name="console-action-column"
        fixed="right"
        :label="t('common.actions')"
        width="104"
        align="right"
      >
        <template #default="{ row }">
          <div class="table-actions">
            <el-button
              v-if="row.version_number !== service?.active_version_number"
              type="primary"
              link
              :icon="RefreshRight"
              :loading="rollingBack"
              @click="handleRollback(row)"
            >
              {{ t("common.rollback") }}
            </el-button>
          </div>
        </template>
      </el-table-column>
    </el-table>
  </DataTableShell>
</template>
