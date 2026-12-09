<script setup lang="ts">
import { useQueryClient } from "@tanstack/vue-query";
import { computed, onScopeDispose, reactive, ref, watch } from "vue";
import { ElMessage } from "element-plus";
import { useI18n } from "vue-i18n";
import { saveColumnMetadata, type TableColumnVO } from "~/api/column";
import { notifyError } from "~/api/http";
import { relationColumnKeys, tableInfoKeys } from "~/api/query-keys";
import { confirmValueMatchingToggle, isValueMatchingSupported } from "~/composables/valueMatching";
import type { InfoListItem } from "~/components/common/InfoList.vue";

const props = defineProps<{
  datasourceId: string;
  datasourceName: string;
  tableId: string;
  tableName: string;
}>();
const emit = defineEmits<{
  saved: [target: { datasourceId: string; tableId: string; session: number }];
  closed: [session: number];
}>();
const { t } = useI18n();
const queryClient = useQueryClient();
const visible = ref(false);
let openedSession = 0;
let closedSession = 0;
const column = ref<(TableColumnVO & { aliases: string[] }) | null>(null);
const detailContext = ref<{ datasourceName: string; tableName: string }>();
const pending = reactive(new Set<string>());
const targetKey = (sourceId: string, tableId: string, columnId: string) =>
  JSON.stringify([sourceId, tableId, columnId]);
const saving = computed(() =>
  Boolean(
    column.value?.id && pending.has(targetKey(props.datasourceId, props.tableId, column.value.id)),
  ),
);
let disposed = false;
onScopeDispose(() => (disposed = true));
const facts = computed<InfoListItem[]>(() => [
  {
    key: "source",
    label: t("common.dataSource"),
    value: detailContext.value?.datasourceName,
    wrap: true,
  },
  {
    key: "table",
    label: t("common.tableName"),
    value: detailContext.value?.tableName,
    mono: true,
    wrap: true,
  },
  {
    key: "name",
    label: t("column.columnName"),
    value: column.value?.name,
    mono: true,
    copyable: true,
    wrap: true,
  },
]);

function open(target: TableColumnVO, session: number) {
  openedSession = session;
  detailContext.value = { datasourceName: props.datasourceName, tableName: props.tableName };
  column.value = { ...target, aliases: [...(target.aliases ?? [])] };
  visible.value = true;
}

function closeDialog(done?: () => void) {
  closedSession = openedSession;
  visible.value = false;
  done?.();
}

watch([() => props.datasourceId, () => props.tableId], () => closeDialog(), { flush: "sync" });

async function save() {
  const draft = column.value;
  if (!visible.value || !draft?.id || saving.value) return;

  const { datasourceId, tableId } = props;
  const session = openedSession;
  const key = targetKey(datasourceId, tableId, draft.id);
  const ownsDialog = () =>
    !disposed &&
    visible.value &&
    column.value === draft &&
    props.datasourceId === datasourceId &&
    props.tableId === tableId;

  pending.add(key);
  try {
    // The write and its cache refresh belong to the field captured at submission.
    await saveColumnMetadata(datasourceId, tableId, { ...draft, aliases: [...draft.aliases] });
    void queryClient.invalidateQueries({
      queryKey: tableInfoKeys.columns(datasourceId, tableId),
      exact: true,
    });
    void queryClient.invalidateQueries(relationColumnKeys.forTable(tableId));
    if (ownsDialog()) {
      ElMessage.success(t("common.saveSuccess"));
      emit("saved", { datasourceId, tableId, session });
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
  <el-dialog
    v-model="visible"
    :title="t('column.editTitle')"
    width="600px"
    :before-close="closeDialog"
    @closed="emit('closed', closedSession)"
  >
    <template v-if="column">
      <InfoList class="mb-4" :items="facts" />
      <el-form :model="column" label-width="120px">
        <el-form-item :label="t('common.aliases')">
          <AliasTagEditor v-model="column.aliases" />
        </el-form-item>
        <el-form-item :label="t('column.description')">
          <el-input
            v-model="column.description"
            :placeholder="t('column.enterDescription')"
            type="textarea"
            :autosize="{ minRows: 3, maxRows: 10 }"
          />
        </el-form-item>
        <el-form-item :label="t('column.valueMatching')">
          <el-switch
            v-if="isValueMatchingSupported(column.column_type)"
            v-model="column.extract_value_enabled"
            :before-change="() => confirmValueMatchingToggle(column!)"
          />
          <span v-else class="text-xs text-[var(--ep-text-color-placeholder)]">
            {{ t("column.valueMatchingUnsupported") }}
          </span>
        </el-form-item>
      </el-form>
    </template>
    <template #footer>
      <el-button @click="closeDialog()">{{ t("common.cancel") }}</el-button>
      <el-button type="primary" :disabled="!column?.id" :loading="saving" @click="save">{{
        t("common.save")
      }}</el-button>
    </template>
  </el-dialog>
</template>
