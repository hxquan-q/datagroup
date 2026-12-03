<script setup lang="ts">
import { computed, ref } from "vue";
import { ElMessage } from "element-plus";
import { useI18n } from "vue-i18n";
import { notifyError } from "~/api/http";
import { updateTable, type TableInfoVO } from "~/api/tableinfo";
import type { InfoListItem } from "~/components/common/InfoList.vue";

const props = defineProps<{ datasourceId: string }>();
const emit = defineEmits<{ saved: [] }>();
const { t } = useI18n();
const visible = ref(false);
const saving = ref(false);
const table = ref<(TableInfoVO & { aliases: string[] }) | null>(null);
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

async function save() {
  if (!table.value) return;
  saving.value = true;
  try {
    await updateTable(props.datasourceId, table.value.id, table.value);
    ElMessage.success(t("common.saveSuccess"));
    visible.value = false;
    emit("saved");
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    saving.value = false;
  }
}

defineExpose({ open });
</script>

<template>
  <el-dialog v-model="visible" :title="t('common.edit')" width="600px">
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
      <el-button @click="visible = false">{{ t("common.cancel") }}</el-button>
      <el-button type="primary" :loading="saving" @click="save">{{ t("common.save") }}</el-button>
    </template>
  </el-dialog>
</template>
