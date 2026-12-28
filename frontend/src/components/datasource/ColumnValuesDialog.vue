<script setup lang="ts">
import { Input } from "~/components/ui/input";
import { LoaderCircle, X } from "@lucide/vue";
import { Button } from "~/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "~/components/ui/dialog";
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "~/components/ui/select";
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

const manualAddButton = useTemplateRef<InstanceType<typeof Button>>("manualAddButton");
const extractButton = useTemplateRef<InstanceType<typeof Button>>("extractButton");
let opener: HTMLElement | null;
function cancelDraft() {
  handleCancelDraftValue();
  void nextTick(() => {
    if (valuesDialogVisible.value) manualAddButton.value?.$el.focus();
  });
}

let discardPending = false;
let disposed = false;
onBeforeUnmount(() => (disposed = true));

async function closeValuesDialog() {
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
}

defineExpose({
  open: (column: Parameters<typeof open>[0]) => {
    opener = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    return open(column);
  },
});
</script>

<template>
  <Dialog :open="valuesDialogVisible" @update:open="!$event && closeValuesDialog()">
    <DialogContent
      class="values-dialog flex max-h-[92dvh] w-[94vw] max-w-[780px] flex-col p-4 sm:p-6"
      @pointer-down-outside.prevent
      @focus-outside.prevent
      @close-auto-focus.prevent="!valuesDialogVisible && opener?.focus()"
    >
      <DialogHeader class="max-h-[25dvh] shrink-0 overflow-y-auto pr-6">
        <DialogTitle class="break-all">
          {{
            currentColumn
              ? t("column.manageValuesTitle", { columnName: currentColumn.name })
              : t("column.manageValues")
          }}
        </DialogTitle>
        <DialogDescription>{{
          t("column.sampleLimitHint", { limit: sampleLimit })
        }}</DialogDescription>
      </DialogHeader>
      <div class="min-h-0 overflow-y-auto">
        <p v-if="savingValues" role="status" class="mb-3 text-xs text-muted-foreground">
          {{ t("column.savingValueChanges") }}
        </p>
        <Alert v-if="valuesLoadError" variant="destructive" class="mb-3" :aria-busy="valuesLoading">
          <AlertTitle>{{ t("common.loadFailed") }}</AlertTitle>
          <AlertDescription>{{ valuesLoadError }}</AlertDescription>
          <Button
            type="button"
            size="sm"
            variant="outline"
            class="col-start-2 mt-2 justify-self-start"
            :disabled="valuesLoading || hasDraftRow"
            @click="retryValueLookup"
          >
            {{ t("column.retryLookup") }}
          </Button>
        </Alert>
        <DataTableShell
          compact
          :loading="valuesLoading"
          :total="valuesLoadError ? 0 : valuesTotal"
          :page="valuesPage"
          :page-size="valuesPageSize"
          :page-sizes="[valuesPageSize]"
          @page-change="handleValuePageChange"
        >
          <template #toolbar>
            <ListToolbar
              v-model="valueSearchKeyword"
              catalog
              :placeholder="t('column.valueSearchPlaceholder')"
            >
              <template #actions>
                <div class="flex flex-wrap items-center justify-end gap-2">
                  <Select
                    v-if="valuesTotal && !valuesLoadError"
                    :model-value="valuesPageSize"
                    :disabled="valuesLoading"
                    @update:model-value="handleValuePageSizeChange(Number($event))"
                  >
                    <SelectTrigger class="w-auto" :aria-label="t('common.rowsPerPage')">
                      <SelectValue />
                    </SelectTrigger>
                    <SelectContent>
                      <SelectItem v-for="size in valuePageSizes" :key="size" :value="size">
                        {{ t("common.pageSizeOption", { size }) }}
                      </SelectItem>
                    </SelectContent>
                  </Select>
                  <Button
                    ref="extractButton"
                    type="button"
                    variant="outline"
                    :disabled="valuesLoading || savingValues || hasDraftRow || extractingValues"
                    @click="handleExtractValues"
                  >
                    <LoaderCircle
                      v-if="extractingValues"
                      class="animate-spin motion-reduce:animate-none"
                      aria-hidden="true"
                    />
                    {{ t("column.extractButton") }}
                  </Button>
                  <Button
                    ref="manualAddButton"
                    type="button"
                    variant="outline"
                    :disabled="valuesLoading || savingValues || extractingValues"
                    @click="handleAddDraftValue"
                  >
                    {{ t("column.manualAdd") }}
                  </Button>
                </div>
              </template>
            </ListToolbar>
          </template>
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
                  <Input
                    v-if="row._isDraft"
                    :ref="$index === 0 ? setDraftValueInputRef : undefined"
                    v-model="row.value"
                    :placeholder="t('column.enterValue')"
                    :aria-label="t('column.enterValue')"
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
                  <StatusBadge v-for="syn in row.synonyms" :key="syn" variant="tag"
                    >{{ syn }}
                    <Button
                      v-if="!savingValues"
                      type="button"
                      variant="ghost"
                      size="icon"
                      class="size-5"
                      :aria-label="t('common.delete') + ' ' + syn"
                      @click="removeSynonym(row, syn)"
                      ><X :size="14" aria-hidden="true" /></Button
                  ></StatusBadge>

                  <!-- 同义词输入框 -->
                  <Input
                    v-if="row._editing"
                    v-model="row._synonymInput"
                    :disabled="savingValues"
                    class="w-24"
                    :placeholder="t('column.synonymPlaceholder')"
                    :aria-label="t('column.synonymPlaceholder')"
                    @keyup.enter="handleSynonymConfirm(row)"
                    @blur="handleSynonymConfirm(row)"
                  />
                  <Button
                    v-else
                    type="button"
                    variant="link"
                    size="sm"
                    :disabled="savingValues"
                    @click="showSynonymInput(row)"
                  >
                    + {{ t("common.add") }}
                  </Button>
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
                    <Button type="button" variant="link" @click="handleConfirmDraftValue(row)">
                      {{ t("common.confirm") }}
                    </Button>
                    <Button type="button" variant="link" @click="cancelDraft">
                      {{ t("common.cancel") }}
                    </Button>
                  </template>
                  <Button
                    v-else
                    type="button"
                    variant="link-destructive"
                    :disabled="savingValues"
                    @click="handleDeleteValue(row)"
                  >
                    {{ t("common.delete") }}
                  </Button>
                </div>
              </template>
            </el-table-column>
            <template #empty>
              <Empty v-if="!valuesLoadError && !valuesLoading" class="py-4">
                <EmptyHeader>
                  <EmptyDescription>
                    {{
                      valueSearchKeyword ? t("column.noValueSearchResult") : t("column.noValues")
                    }}
                  </EmptyDescription>
                </EmptyHeader>
              </Empty>
              <span v-else aria-hidden="true"></span>
            </template>
          </el-table>
        </DataTableShell>
      </div>
      <DialogFooter class="shrink-0">
        <Button
          type="button"
          variant="outline"
          :disabled="savingValues || extractingValues"
          @click="closeValuesDialog()"
        >
          {{ t("common.cancel") }}
        </Button>
        <Button type="button" :disabled="savingValues" @click="handleSaveValues">
          <LoaderCircle
            v-if="savingValues"
            class="animate-spin motion-reduce:animate-none"
            aria-hidden="true"
          />
          {{ t("common.save") }}
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>

  <Dialog v-model:open="extractDialogVisible">
    <DialogContent
      class="max-h-[92dvh] w-[94vw] max-w-lg overflow-y-auto"
      @pointer-down-outside.prevent
      @close-auto-focus.prevent="extractButton?.$el.focus()"
    >
      <DialogHeader class="pr-6">
        <DialogTitle>{{ t("column.extractConfirmTitle") }}</DialogTitle>
        <DialogDescription>{{ t("column.extractConfirmMessage") }}</DialogDescription>
      </DialogHeader>
      <DialogFooter>
        <Button type="button" variant="outline" @click="handleConfirmExtract(true)">
          {{ t("column.extractOverwrite") }}
        </Button>
        <Button type="button" @click="handleConfirmExtract(false)">
          {{ t("column.extractAppend") }}
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>
</template>
