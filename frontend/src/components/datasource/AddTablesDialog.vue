<script setup lang="ts">
import { computed, ref } from "vue";
import { ElMessage } from "element-plus";
import { useI18n } from "vue-i18n";
import { getSchemas, getTables, type TableVO } from "~/api/datasource";
import { notifyError } from "~/api/http";
import { batchAddTables, getAddedTables, type AddedTable } from "~/api/tableinfo";

const props = defineProps<{ datasourceId: string; defaultSchema?: string }>();
const emit = defineEmits<{ added: [] }>();
const { t } = useI18n();

interface TransferItem {
  key: string;
  label: string;
  comment?: string;
  disabled: boolean;
}

const visible = ref(false);
const schemas = ref<string[]>([]);
const selectedSchema = ref("");
const availableTables = ref<TableVO[]>([]);
const selectedTables = ref<string[]>([]);
const addedTables = ref<AddedTable[]>([]);
const schemaLoading = ref(false);
const tablesLoading = ref(false);
const adding = ref(false);

const transferData = computed<TransferItem[]>(() =>
  availableTables.value.map((table) => ({
    key: table.name,
    label: table.name,
    comment: table.comment,
    disabled: addedTables.value.some(
      (added) => added.schema === selectedSchema.value && added.name === table.name,
    ),
  })),
);

function filterTable(query: string, item: TransferItem) {
  if (!query) return true;
  const q = query.toLowerCase();
  return item.label.toLowerCase().includes(q) || Boolean(item.comment?.toLowerCase().includes(q));
}

async function open() {
  visible.value = true;
  selectedSchema.value = "";
  availableTables.value = [];
  selectedTables.value = [];
  schemaLoading.value = true;
  try {
    [schemas.value, addedTables.value] = await Promise.all([
      getSchemas(props.datasourceId),
      getAddedTables(props.datasourceId),
    ]);
    if (props.defaultSchema && schemas.value.includes(props.defaultSchema)) {
      selectedSchema.value = props.defaultSchema;
      await changeSchema(props.defaultSchema);
    }
  } catch (error) {
    notifyError(error, t("common.loadFailed"));
  } finally {
    schemaLoading.value = false;
  }
}

async function changeSchema(schema: string) {
  selectedTables.value = [];
  if (!schema) {
    availableTables.value = [];
    return;
  }
  tablesLoading.value = true;
  try {
    availableTables.value = await getTables(props.datasourceId, schema);
  } catch (error) {
    notifyError(error, t("common.loadFailed"));
  } finally {
    tablesLoading.value = false;
  }
}

async function addSelected() {
  if (selectedTables.value.length === 0) {
    ElMessage.warning(t("tableInfo.selectAtLeastOne"));
    return;
  }
  adding.value = true;
  try {
    const schema = selectedSchema.value;
    await batchAddTables(
      props.datasourceId,
      selectedTables.value.map((name) => ({ name, schema })),
    );
    ElMessage.success(t("tableInfo.addSuccess"));
    visible.value = false;
    emit("added");
  } catch (error) {
    notifyError(error, t("tableInfo.addFailed"));
  } finally {
    adding.value = false;
  }
}

defineExpose({ open });
</script>

<template>
  <el-dialog v-model="visible" :title="t('tableInfo.addTable')" width="700px" destroy-on-close>
    <p class="mb-4 text-xs leading-5 text-[var(--ep-text-color-secondary)]">
      {{ t("tableInfo.addTableHint") }}
    </p>
    <el-form label-width="100px">
      <el-form-item :label="t('common.schema')" required>
        <el-select
          v-model="selectedSchema"
          :placeholder="t('tableInfo.selectSchema')"
          :loading="schemaLoading"
          @change="changeSchema"
        >
          <el-option v-for="schema in schemas" :key="schema" :label="schema" :value="schema" />
        </el-select>
      </el-form-item>
      <el-form-item v-if="selectedSchema" v-loading="tablesLoading">
        <el-transfer
          v-model="selectedTables"
          :data="transferData"
          filterable
          :filter-method="filterTable"
          :filter-placeholder="t('tableInfo.searchPlaceholder')"
          :titles="[t('tableInfo.availableTables'), t('tableInfo.selectedTables')]"
          :button-texts="['', '']"
        >
          <template #default="{ option }">
            <el-tooltip placement="top" :show-after="200" :enterable="false">
              <template #content>
                <div class="font-mono text-xs">{{ option.label }}</div>
                <div
                  v-if="option.comment"
                  class="mt-0.5 max-w-xs break-words text-xs text-[var(--ep-text-color-secondary)] opacity-85"
                >
                  {{ option.comment }}
                </div>
              </template>
              <span class="flex min-w-0 items-center gap-2">
                <span class="truncate">{{ option.label }}</span>
                <span
                  v-if="option.disabled"
                  class="shrink-0 text-xs text-[var(--ep-text-color-placeholder)]"
                >
                  {{ t("tableInfo.alreadyAdded") }}
                </span>
              </span>
            </el-tooltip>
          </template>
          <template #left-empty>
            <span>{{ t("tableInfo.emptyList") }}</span>
          </template>
          <template #right-empty>
            <span>{{ t("tableInfo.emptySelected") }}</span>
          </template>
        </el-transfer>
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="visible = false">{{ t("common.cancel") }}</el-button>
      <el-button type="primary" :loading="adding" @click="addSelected">
        {{
          selectedTables.length
            ? t("tableInfo.addSelectedCount", { count: selectedTables.length })
            : t("tableInfo.addSelected")
        }}
      </el-button>
    </template>
  </el-dialog>
</template>
