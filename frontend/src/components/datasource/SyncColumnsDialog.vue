<script setup lang="ts">
import { ref } from "vue";
import { ElMessage } from "element-plus";
import { useI18n } from "vue-i18n";
import { notifyError } from "~/api/http";
import { syncColumns, type TableInfoVO } from "~/api/tableinfo";

const props = defineProps<{ datasourceId: string }>();
const emit = defineEmits<{ synced: [tableId: string] }>();
const { t } = useI18n();
const visible = ref(false);
const syncing = ref(false);
const overwrite = ref(true);
const table = ref<TableInfoVO | null>(null);

function open(target: TableInfoVO) {
  table.value = target;
  visible.value = true;
}

async function confirmSync() {
  if (!table.value) return;
  syncing.value = true;
  try {
    await syncColumns(props.datasourceId, table.value.id, overwrite.value);
    ElMessage.success(t("tableInfo.syncSuccess"));
    visible.value = false;
    emit("synced", table.value.id);
  } catch (error) {
    notifyError(error, t("tableInfo.syncFailed"));
  } finally {
    syncing.value = false;
  }
}

defineExpose({ open });
</script>

<template>
  <el-dialog v-model="visible" :title="t('tableInfo.syncColumns')" width="480px">
    <p class="mb-4">{{ t("tableInfo.syncColumnsConfirm") }}</p>
    <el-checkbox v-model="overwrite">{{ t("tableInfo.syncColumnsOverwrite") }}</el-checkbox>
    <template #footer>
      <el-button @click="visible = false">{{ t("common.cancel") }}</el-button>
      <el-button type="primary" :loading="syncing" @click="confirmSync">
        {{ t("common.confirmSync") }}
      </el-button>
    </template>
  </el-dialog>
</template>
