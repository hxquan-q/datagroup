<script setup lang="ts">
import { Search } from "@lucide/vue";
import type { ButtonInstance } from "element-plus";
import { nextTick, onBeforeUnmount, useTemplateRef } from "vue";
import { useI18n } from "vue-i18n";
import { confirm } from "~/composables/confirm";
import { useColumnValuesEditor } from "~/composables/useColumnValuesEditor";
import Empty from "~/components/ui/empty/Empty.vue";
import EmptyDescription from "~/components/ui/empty/EmptyDescription.vue";
import EmptyHeader from "~/components/ui/empty/EmptyHeader.vue";
import Alert from "~/components/ui/alert/Alert.vue";
import AlertDescription from "~/components/ui/alert/AlertDescription.vue";
import AlertTitle from "~/components/ui/alert/AlertTitle.vue";

const props = defineProps<{ datasourceId: string; tableId: string }>();
const { t } = useI18n();
const {
  currentColumn,
  valuesDialogVisible,
  valuesLoading,
  valuesLoadError,
  retryValueLookup,
  valueSearchKeyword,
  valuesPage,
  valuesPageSize,
  valuesTotal,
  valuePageSizes,
  extractDialogVisible,
  extractingValues,
  savingValues,
  sampleLimit,
  tableMaxHeight,
  hasDraftRow,
  hasUnsavedValueChanges,
  displayedColumnValues,
  setDraftValueInputRef,
  open,
  handleExtractValues,
  handleConfirmExtract,
  handleAddDraftValue,
  handleConfirmDraftValue,
  handleCancelDraftValue,
  handleDeleteValue,
  handleSynonymConfirm,
  showSynonymInput,
  removeSynonym,
  handleSaveValues,
  handleValuePageChange,
  handleValuePageSizeChange,
} = useColumnValuesEditor(
  () => props.datasourceId,
  () => props.tableId,
);

const manualAddButton = useTemplateRef<ButtonInstance>("manualAddButton");

function cancelDraft() {
  handleCancelDraftValue();
  void nextTick(() => {
    if (valuesDialogVisible.value) manualAddButton.value?.ref?.focus();
  });
}

let discardPending = false;
let disposed = false;
onBeforeUnmount(() => (disposed = true));

async function closeValuesDialog(done?: () => void) {
  if (disposed || !valuesDialogVisible.value || discardPending) return;
  if (hasUnsavedValueChanges.value && !savingValues.value) {
    const { datasourceId, tableId } = props;
    const column = currentColumn.value;
    const ownsDialog = () =>
      !disposed &&
      valuesDialogVisible.value &&
      props.datasourceId === datasourceId &&
      props.tableId === tableId &&
      currentColumn.value === column;
    discardPending = true;
    try {
      // Open the nested confirmation after the initiating dismissal event has finished.
      await new Promise<void>((resolve) => window.setTimeout(resolve, 0));
      if (!ownsDialog()) return;
      const confirmed = await confirm({
        title: t("common.unsavedChanges"),
        description: t("column.discardValueChanges"),
        confirmText: t("common.discard"),
        tone: "danger",
      });
      if (!confirmed || !ownsDialog()) return;
    } finally {
      discardPending = false;
    }
  }

  valuesDialogVisible.value = false;
  done?.();
}

defineExpose({ open });
</script>

<template>
  <el-dialog
    v-model="valuesDialogVisible"
    :title="
      currentColumn
        ? t('column.manageValuesTitle', { columnName: currentColumn.name })
        : t('column.manageValues')
    "
    width="780px"
    :close-on-click-modal="false"
    :before-close="closeValuesDialog"
    class="values-dialog"
  >
    <div class="values-dialog-content">
      <!-- 操作栏：搜索 + 抽取 + 添加 -->
      <div class="mb-4 flex flex-col gap-3 md:flex-row md:items-center md:justify-between">
        <el-input
          v-model="valueSearchKeyword"
          clearable
          class="min-w-0 md:max-w-sm"
          :aria-label="t('column.valueSearchPlaceholder')"
          :placeholder="t('column.valueSearchPlaceholder')"
        >
          <template #prefix>
            <el-icon><Search /></el-icon>
          </template>
        </el-input>

        <div class="values-toolbar-actions flex shrink-0 flex-wrap items-center gap-2">
          <el-button
            :loading="extractingValues"
            :disabled="valuesLoading || savingValues || hasDraftRow"
            @click="handleExtractValues"
          >
            {{ t("column.extractButton") }}
          </el-button>
          <el-button
            ref="manualAddButton"
            :disabled="valuesLoading || savingValues || extractingValues"
            @click="handleAddDraftValue"
          >
            {{ t("column.manualAdd") }}
          </el-button>
        </div>
      </div>

      <div class="mb-3 text-xs text-[var(--ep-text-color-secondary)]">
        {{ t("column.sampleLimitHint", { limit: sampleLimit }) }}
      </div>

      <p
        v-if="savingValues"
        role="status"
        class="mb-3 text-xs text-[var(--ep-text-color-secondary)]"
      >
        {{ t("column.savingValueChanges") }}
      </p>

      <!-- 值列表表格 -->
      <Alert v-if="valuesLoadError" variant="destructive" class="mb-3" :aria-busy="valuesLoading">
        <AlertTitle>{{ t("common.loadFailed") }}</AlertTitle>
        <AlertDescription>{{ valuesLoadError }}</AlertDescription>
        <el-button
          size="small"
          plain
          class="col-start-2 mt-2 justify-self-start"
          :disabled="valuesLoading || hasDraftRow"
          @click="retryValueLookup"
        >
          {{ t("column.retryLookup") }}
        </el-button>
      </Alert>
      <DataTableShell
        compact
        :loading="valuesLoading"
        :total="valuesLoadError ? 0 : valuesTotal"
        :page="valuesPage"
        :page-size="valuesPageSize"
        :page-sizes="valuePageSizes"
        @page-change="handleValuePageChange"
        @page-size-change="handleValuePageSizeChange"
      >
        <el-table
          :data="displayedColumnValues"
          :aria-busy="savingValues"
          class="console-responsive-table console-list-table w-full"
          :max-height="tableMaxHeight"
        >
          <!-- @vue-generic {import("~/composables/useColumnValuesEditor").EditableColumnValue} -->
          <el-table-column :label="t('column.valueLabel')" min-width="180">
            <template #default="{ row, $index }">
              <div class="flex items-center gap-2">
                <StatusBadge v-if="row._isDraft" tone="success">
                  {{ t("column.newValueTag") }}
                </StatusBadge>
                <el-input
                  v-if="row._isDraft"
                  :ref="$index === 0 ? setDraftValueInputRef : undefined"
                  v-model="row.value"
                  :placeholder="t('column.enterValue')"
                  @keyup.enter="handleConfirmDraftValue(row)"
                  @keydown.esc.stop.prevent="cancelDraft"
                />
                <ListCellText v-else :value="row.value" />
              </div>
            </template>
          </el-table-column>

          <!-- 同义词列（行内编辑） -->
          <!-- @vue-generic {import("~/composables/useColumnValuesEditor").EditableColumnValue} -->
          <el-table-column :label="t('column.synonyms')" min-width="220">
            <template #default="{ row }">
              <div class="console-cell-scroll" tabindex="0" :aria-label="t('column.synonyms')">
                <el-tag
                  v-for="syn in row.synonyms"
                  :key="syn"
                  size="small"
                  :closable="!savingValues"
                  @close="removeSynonym(row, syn)"
                >
                  {{ syn }}
                </el-tag>

                <!-- 同义词输入框 -->
                <el-input
                  v-if="row._editing"
                  v-model="row._synonymInput"
                  :disabled="savingValues"
                  class="!w-24"
                  size="small"
                  :placeholder="t('column.synonymPlaceholder')"
                  @keyup.enter="handleSynonymConfirm(row)"
                  @blur="handleSynonymConfirm(row)"
                />
                <el-button
                  v-else
                  link
                  size="small"
                  :disabled="savingValues"
                  @click="showSynonymInput(row)"
                >
                  + {{ t("common.add") }}
                </el-button>
              </div>
            </template>
          </el-table-column>

          <!-- @vue-generic {import("~/composables/useColumnValuesEditor").EditableColumnValue} -->
          <el-table-column
            class-name="console-action-column"
            :label="t('common.actions')"
            width="104"
            fixed="right"
            align="right"
          >
            <template #default="{ row }">
              <div class="table-actions">
                <template v-if="row._isDraft">
                  <el-button link type="primary" @click="handleConfirmDraftValue(row)">
                    {{ t("common.confirm") }}
                  </el-button>
                  <el-button link @click="cancelDraft">
                    {{ t("common.cancel") }}
                  </el-button>
                </template>
                <el-button
                  v-else
                  link
                  type="danger"
                  :disabled="savingValues"
                  @click="handleDeleteValue(row)"
                >
                  {{ t("common.delete") }}
                </el-button>
              </div>
            </template>
          </el-table-column>
          <template #empty>
            <Empty v-if="!valuesLoadError && !valuesLoading" class="py-4">
              <EmptyHeader>
                <EmptyDescription>
                  {{ valueSearchKeyword ? t("column.noValueSearchResult") : t("column.noValues") }}
                </EmptyDescription>
              </EmptyHeader>
            </Empty>
            <span v-else aria-hidden="true"></span>
          </template>
        </el-table>
      </DataTableShell>
    </div>

    <template #footer>
      <el-button :disabled="savingValues || extractingValues" @click="closeValuesDialog()">
        {{ t("common.cancel") }}
      </el-button>
      <el-button type="primary" :loading="savingValues" @click="handleSaveValues">
        {{ t("common.save") }}
      </el-button>
    </template>
  </el-dialog>

  <!-- 抽取确认弹框 -->
  <el-dialog
    v-model="extractDialogVisible"
    :title="t('column.extractConfirmTitle')"
    width="35%"
    :close-on-click-modal="false"
  >
    <p class="text-[var(--ep-text-color-regular)] mb-6">
      {{ t("column.extractConfirmMessage") }}
    </p>
    <div class="flex gap-3">
      <el-button class="flex-1" @click="handleConfirmExtract(true)">
        {{ t("column.extractOverwrite") }}
      </el-button>
      <el-button type="primary" class="flex-1" @click="handleConfirmExtract(false)">
        {{ t("column.extractAppend") }}
      </el-button>
    </div>
  </el-dialog>
</template>

<style scoped>
.values-toolbar-actions :deep(.ep-button + .ep-button) {
  margin-inline-start: 0;
}
</style>
