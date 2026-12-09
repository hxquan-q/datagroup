<script setup lang="ts">
import { computed, onScopeDispose, reactive, ref, watch } from "vue";
import { useQueryClient } from "@tanstack/vue-query";
import { ElMessage } from "element-plus";
import { useI18n } from "vue-i18n";
import { notifyError } from "~/api/http";
import { relationColumnKeys, tableInfoKeys } from "~/api/query-keys";
import { syncColumns, type TableInfoVO } from "~/api/tableinfo";

const props = defineProps<{ datasourceId: string }>();

const { t } = useI18n();
const queryClient = useQueryClient();
const visible = ref(false);
const pending = reactive(new Set<string>());
const targetKey = (sourceId: string, tableId: string) => JSON.stringify([sourceId, tableId]);
let dialogRevision = 0;
let disposed = false;
onScopeDispose(() => (disposed = true));
const overwrite = ref(true);
const table = ref<TableInfoVO | null>(null);
const syncing = computed(
  () => table.value !== null && pending.has(targetKey(props.datasourceId, table.value.id)),
);

watch(visible, () => dialogRevision++, { flush: "sync" });
watch(
  () => props.datasourceId,
  () => (visible.value = false),
  { flush: "sync" },
);

function open(target: TableInfoVO) {
  dialogRevision++;
  table.value = target;
  visible.value = true;
}

async function confirmSync() {
  if (!visible.value || !table.value || syncing.value) return;
  const sourceId = props.datasourceId;
  const tableId = table.value.id;
  const revision = dialogRevision;
  const overwriteExisting = overwrite.value;
  const key = targetKey(sourceId, tableId);
  const ownsDialog = () => !disposed && visible.value && dialogRevision === revision;

  pending.add(key);
  try {
    // A metadata write may complete after its initiating dialog closes.
    await syncColumns(sourceId, tableId, overwriteExisting);
    void queryClient.invalidateQueries({ queryKey: tableInfoKeys.list(sourceId), exact: true });
    void queryClient.invalidateQueries({ queryKey: tableInfoKeys.table(sourceId, tableId) });
    void queryClient.invalidateQueries(relationColumnKeys.forTable(tableId));

    if (ownsDialog()) {
      ElMessage.success(t("tableInfo.syncSuccess"));
      visible.value = false;
    }
  } catch (error) {
    if (ownsDialog()) notifyError(error, t("tableInfo.syncFailed"));
  } finally {
    pending.delete(key);
  }
}

defineExpose({ open });
</script>

<template>
  <el-dialog v-model="visible" :title="t('tableInfo.syncColumns')" width="480px">
    <p v-if="table" class="mb-2 break-all font-mono text-sm font-semibold">
      {{ table.schema ? `${table.schema}.${table.name}` : table.name }}
    </p>
    <p class="mb-4">{{ t("tableInfo.syncColumnsConfirm") }}</p>
    <el-checkbox v-model="overwrite" :disabled="syncing">{{
      t("tableInfo.syncColumnsOverwrite")
    }}</el-checkbox>
    <template #footer>
      <el-button @click="visible = false">{{ t("common.cancel") }}</el-button>
      <el-button type="primary" :loading="syncing" @click="confirmSync">
        {{ t("common.confirmSync") }}
      </el-button>
    </template>
  </el-dialog>
</template>
