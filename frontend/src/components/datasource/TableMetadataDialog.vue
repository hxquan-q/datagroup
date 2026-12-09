<script setup lang="ts">
import { useQueryClient } from "@tanstack/vue-query";
import { computed, onScopeDispose, reactive, ref, watch } from "vue";
import { ElMessage } from "element-plus";
import { useI18n } from "vue-i18n";
import { notifyError } from "~/api/http";
import { tableInfoKeys } from "~/api/query-keys";
import { updateTable, type TableInfoVO } from "~/api/tableinfo";
import type { InfoListItem } from "~/components/common/InfoList.vue";

const props = defineProps<{ datasourceId: string }>();
const { t } = useI18n();
const queryClient = useQueryClient();
const visible = ref(false);
const table = ref<(TableInfoVO & { aliases: string[] }) | null>(null);
const pending = reactive(new Set<string>());
const targetKey = (sourceId: string, tableId: string) => JSON.stringify([sourceId, tableId]);
const saving = computed(
  () => table.value !== null && pending.has(targetKey(props.datasourceId, table.value.id)),
);
let disposed = false;
onScopeDispose(() => (disposed = true));
const facts = computed<InfoListItem[]>(() => [
  {
    key: "name",
    label: t("common.tableName"),
    value: table.value?.name,
    mono: true,
    copyable: true,
  },
]);

function open(target: TableInfoVO) {
  table.value = { ...target, aliases: [...(target.aliases ?? [])] };
  visible.value = true;
}

function closeDialog(done?: () => void) {
  visible.value = false;
  done?.();
}

watch(
  () => props.datasourceId,
  () => closeDialog(),
  { flush: "sync" },
);

async function save() {
  const draft = table.value;
  if (!visible.value || !draft || saving.value) return;

  const { datasourceId } = props;
  const tableId = draft.id;
  const key = targetKey(datasourceId, tableId);
  const ownsDialog = () =>
    !disposed && visible.value && table.value === draft && props.datasourceId === datasourceId;

  pending.add(key);
  try {
    // The write and its cache refresh belong to the source captured at submission.
    await updateTable(datasourceId, tableId, { ...draft, aliases: [...draft.aliases] });
    void queryClient.invalidateQueries({ queryKey: tableInfoKeys.list(datasourceId), exact: true });
    if (ownsDialog()) {
      ElMessage.success(t("common.saveSuccess"));
      closeDialog();
    }
  } catch (error) {
    if (ownsDialog()) notifyError(error, t("common.operationFailed"));
  } finally {
    pending.delete(key);
  }
}

defineExpose({ open });
</script>

<template>
  <el-dialog v-model="visible" :title="t('common.edit')" width="600px" :before-close="closeDialog">
    <template v-if="table">
      <InfoList layout="inline" class="mb-4" :items="facts" />
      <el-form :model="table" label-width="120px">
        <el-form-item :label="t('common.aliases')">
          <AliasTagEditor v-model="table.aliases" />
        </el-form-item>
        <el-form-item :label="t('common.description')">
          <el-input
            v-model="table.description"
            :placeholder="t('common.placeholder.description')"
            type="textarea"
            :autosize="{ minRows: 3, maxRows: 10 }"
          />
        </el-form-item>
      </el-form>
    </template>
    <template #footer>
      <el-button @click="closeDialog()">{{ t("common.cancel") }}</el-button>
      <el-button type="primary" :loading="saving" @click="save">{{ t("common.save") }}</el-button>
    </template>
  </el-dialog>
</template>
