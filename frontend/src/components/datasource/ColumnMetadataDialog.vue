<script setup lang="ts">
import { computed, ref } from "vue";
import { ElMessage } from "element-plus";
import { useI18n } from "vue-i18n";
import { saveColumnMetadata, type TableColumnVO } from "~/api/column";
import { notifyError } from "~/api/http";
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
const visible = ref(false);
const saving = ref(false);
let openedSession = 0;
const column = ref<(TableColumnVO & { aliases: string[] }) | null>(null);
const detailContext = ref<{ datasourceName: string; tableName: string }>();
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

async function save() {
  if (!column.value) return;
  const { datasourceId, tableId } = props;
  const session = openedSession;
  saving.value = true;
  try {
    await saveColumnMetadata(datasourceId, tableId, column.value);
    ElMessage.success(t("common.saveSuccess"));
    visible.value = false;
    emit("saved", { datasourceId, tableId, session });
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    saving.value = false;
  }
}

defineExpose({ open });
</script>

<template>
  <el-dialog
    v-model="visible"
    :title="t('column.editTitle')"
    width="600px"
    @closed="emit('closed', openedSession)"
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
      <el-button @click="visible = false">{{ t("common.cancel") }}</el-button>
      <el-button type="primary" :loading="saving" @click="save">{{ t("common.save") }}</el-button>
    </template>
  </el-dialog>
</template>
