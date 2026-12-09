import {
  computed,
  nextTick,
  onBeforeUnmount,
  reactive,
  ref,
  watch,
  type ComponentPublicInstance,
} from "vue";
import { ElMessage, ElMessageBox } from "element-plus";
import type { InputInstance } from "element-plus";
import { useI18n } from "vue-i18n";
import {
  extractColumnValues,
  getColumnValues,
  saveColumnValues,
  type ColumnValueVO,
  type TableColumnVO,
} from "~/api/column";
import { normalizeError, notifyError, resolveErrorMessage } from "~/api/error";
import { useSystemStore } from "~/stores/system";

export type EditableColumnValue = ColumnValueVO & {
  _isDraft?: boolean;
};

/** Editable column values, synonyms and drafts for the active table and column. */
export function useColumnValuesEditor(datasourceId: () => string, tableId: () => string) {
  const { t } = useI18n();
  const systemStore = useSystemStore();

  const currentColumn = ref<TableColumnVO | null>(null);
  const valuesDialogVisible = ref(false);
  const columnValues = ref<EditableColumnValue[]>([]);
  const valuesLoading = ref(false);
  const valuesLoadError = ref<string>();
  const valueSearchKeyword = ref("");
  const valuesPage = ref(1);
  const valuesPageSize = ref(10);
  const valuesTotal = ref(0);
  const valuePageSizes = [10, 20, 50, 100];
  const pendingDeletedIds = ref<Set<string>>(new Set());
  const dirtyValueMap = ref<Map<string, EditableColumnValue>>(new Map());
  const createdValues = ref<EditableColumnValue[]>([]);

  // 抽取确认弹框
  const extractDialogVisible = ref(false);
  const draftValue = ref<EditableColumnValue | null>(null);
  const pendingExtractions = reactive(new Set<string>());
  const pendingSaves = reactive(new Set<string>());
  const targetKey = (source: string, table: string, column: string) =>
    JSON.stringify([source, table, column]);
  const currentTarget = computed(() => {
    const column = currentColumn.value?.id;
    return column ? targetKey(datasourceId(), tableId(), column) : "";
  });
  const extractingValues = computed(() => pendingExtractions.has(currentTarget.value));
  const savingValues = computed(() => pendingSaves.has(currentTarget.value));
  let editorVersion = 0;
  let activeValuesLookup: AbortController | undefined;
  let searchDebounceTimer: ReturnType<typeof setTimeout> | undefined;
  let searchPending = false;
  const draftValueInputRef = ref<InputInstance>();
  const setDraftValueInputRef = (el: Element | ComponentPublicInstance | null) => {
    draftValueInputRef.value = (el as InputInstance | null) ?? undefined;
  };

  const maxValueLength = computed(() => systemStore.columnValueLengthLimit ?? 256);
  const normalizeForCompare = (value: string) => value.trim().toLocaleLowerCase();

  // 动态计算表格最大高度：默认显示10行，超过则滚动
  const tableMaxHeight = computed(() =>
    displayedColumnValues.value.length <= 10 ? undefined : 500,
  );
  const hasDraftRow = computed(() => !!draftValue.value);
  const hasUnsavedValueChanges = computed(
    () =>
      hasDraftRow.value ||
      createdValues.value.length > 0 ||
      dirtyValueMap.value.size > 0 ||
      pendingDeletedIds.value.size > 0,
  );
  const displayedColumnValues = computed(() => {
    const rows: EditableColumnValue[] = [];
    if (draftValue.value) {
      rows.push(draftValue.value);
    }

    rows.push(...createdValues.value.filter((item) => !pendingDeletedIds.value.has(item.id)));
    if (!valuesLoadError.value) {
      rows.push(...columnValues.value.filter((item) => !pendingDeletedIds.value.has(item.id)));
    }
    return rows;
  });

  const cloneEditableValue = (item: EditableColumnValue): EditableColumnValue => ({
    id: item.id,
    value: item.value,
    synonyms: [...(item.synonyms || [])],
    _editing: false,
    _synonymInput: "",
    _isDraft: item._isDraft,
  });

  const isSameValueRow = (left: EditableColumnValue, right?: EditableColumnValue): boolean => {
    if (!right) return false;
    if (left === right) return true;
    if (left.id && right.id) return left.id === right.id;
    return false;
  };

  const markDirtyValue = (row: EditableColumnValue) => {
    if (!row.id || row._isDraft || createdValues.value.includes(row)) return;
    dirtyValueMap.value.set(row.id, cloneEditableValue(row));
  };

  const resetValueDialogState = () => {
    valuesPage.value = 1;
    valuesPageSize.value = 10;
    valuesTotal.value = 0;
    valuesLoadError.value = undefined;
    valueSearchKeyword.value = "";
    columnValues.value = [];
    draftValue.value = null;
    pendingDeletedIds.value.clear();
    dirtyValueMap.value.clear();
    createdValues.value = [];
  };

  const clearScheduledSearch = () => {
    clearTimeout(searchDebounceTimer);
    searchDebounceTimer = undefined;
  };

  const cancelValuesLookup = () => {
    const lookup = activeValuesLookup;
    activeValuesLookup = undefined;
    lookup?.abort();
    valuesLoading.value = false;
  };

  const stopValueReads = () => {
    clearScheduledSearch();
    cancelValuesLookup();
  };

  const loadValues = async (openOnSuccess = false) => {
    const column = currentColumn.value?.id;
    if (!column || (!openOnSuccess && !valuesDialogVisible.value)) return;

    clearScheduledSearch();
    searchPending = false;
    activeValuesLookup?.abort();
    const lookup = new AbortController();
    activeValuesLookup = lookup;
    const source = datasourceId();
    const table = tableId();
    const page = valuesPage.value;
    const size = valuesPageSize.value;
    const keyword = valueSearchKeyword.value || undefined;
    const isCurrentLookup = () =>
      activeValuesLookup === lookup &&
      datasourceId() === source &&
      tableId() === table &&
      currentColumn.value?.id === column;

    valuesLoading.value = true;
    try {
      const resp = await getColumnValues(source, table, column, page, size, keyword, lookup.signal);
      if (!isCurrentLookup()) return;

      valuesLoadError.value = undefined;
      valuesTotal.value = resp.total ?? 0;
      valuesPage.value = resp.page ?? page;
      valuesPageSize.value = resp.size ?? size;

      columnValues.value = (resp.data || [])
        .filter((item) => !pendingDeletedIds.value.has(item.id))
        .map((item) => {
          const dirty = dirtyValueMap.value.get(item.id);
          return cloneEditableValue(dirty ?? item);
        });

      if (openOnSuccess) valuesDialogVisible.value = true;
    } catch (error) {
      if (!isCurrentLookup()) return;
      const apiError = normalizeError(error);
      if (apiError.kind === "canceled" || apiError.handled) return;
      console.error("Failed to load column values:", error);
      if (openOnSuccess) {
        notifyError(apiError, t("common.loadFailed"));
      } else {
        valuesLoadError.value = resolveErrorMessage(apiError, t("common.loadFailed"));
      }
    } finally {
      if (activeValuesLookup === lookup) {
        activeValuesLookup = undefined;
        valuesLoading.value = false;
      }
    }
  };

  function retryValueLookup() {
    if (!valuesLoadError.value || valuesLoading.value || hasDraftRow.value) return;
    if (searchPending) valuesPage.value = 1;
    void loadValues();
  }

  function captureValuesSession() {
    const column = currentColumn.value?.id;
    if (!valuesDialogVisible.value || !column) return;
    const source = datasourceId();
    const table = tableId();
    const version = editorVersion;
    return {
      source,
      table,
      column,
      key: targetKey(source, table, column),
      isCurrent: () =>
        valuesDialogVisible.value &&
        editorVersion === version &&
        datasourceId() === source &&
        tableId() === table &&
        currentColumn.value?.id === column,
    };
  }

  // ========== 值抽取相关 ==========

  const handleExtractValues = async () => {
    if (!currentColumn.value?.id || extractingValues.value) return;
    if (hasUnsavedValueChanges.value) {
      ElMessage.warning(t("column.saveBeforeExtract"));
      return;
    }

    extractDialogVisible.value = true;
  };

  const handleConfirmExtract = async (overwrite: boolean) => {
    extractDialogVisible.value = false;
    const session = captureValuesSession();
    if (!session || pendingExtractions.has(session.key)) return;

    pendingExtractions.add(session.key);
    try {
      if (overwrite) {
        try {
          await ElMessageBox.confirm(t("column.extractOverwriteConfirm"), t("common.warning"), {
            type: "warning",
            autofocus: false,
            confirmButtonText: t("common.confirm"),
            cancelButtonText: t("common.cancel"),
          });
        } catch {
          return;
        }
      }

      if (!session.isCurrent()) return;
      if (hasUnsavedValueChanges.value) {
        ElMessage.warning(t("column.saveBeforeExtract"));
        return;
      }
      await extractColumnValues(session.source, session.table, session.column, overwrite);
      if (session.isCurrent()) {
        ElMessage.success(t("column.extractSuccess"));
        valuesPage.value = 1;
        await loadValues();
      }
    } catch (error) {
      if (session.isCurrent()) {
        console.error("Failed to extract column values:", error);
        notifyError(error, t("column.extractFailed"));
      }
    } finally {
      pendingExtractions.delete(session.key);
    }
  };

  // ========== 值列表管理 ==========

  const validateColumnValue = (
    rawValue: string,
    excludeRow?: EditableColumnValue,
  ): string | null => {
    const normalizedInput = rawValue.trim();
    if (!normalizedInput) {
      return t("column.valueRequired");
    }
    if (normalizedInput.length > maxValueLength.value) {
      return t("column.valueLengthExceeded", { max: maxValueLength.value });
    }
    const candidates: EditableColumnValue[] = [];
    if (draftValue.value) {
      candidates.push(draftValue.value);
    }
    candidates.push(...createdValues.value, ...columnValues.value, ...dirtyValueMap.value.values());
    const duplicate = candidates.some(
      (item) =>
        !isSameValueRow(item, excludeRow) &&
        !pendingDeletedIds.value.has(item.id) &&
        normalizeForCompare(item.value) === normalizeForCompare(normalizedInput),
    );
    if (duplicate) {
      return t("column.valueDuplicate");
    }
    return null;
  };

  const focusDraftValueInput = () => {
    nextTick(() => {
      draftValueInputRef.value?.focus();
    });
  };

  const handleAddDraftValue = () => {
    if (savingValues.value) return;
    if (draftValue.value) {
      focusDraftValueInput();
      return;
    }

    draftValue.value = {
      id: "",
      value: "",
      synonyms: [],
      _editing: false,
      _synonymInput: "",
      _isDraft: true,
    };
    focusDraftValueInput();
  };

  const handleConfirmDraftValue = (row: EditableColumnValue) => {
    if (savingValues.value) return;
    if (!row._isDraft) return;

    const validationError = validateColumnValue(row.value, row);
    if (validationError) {
      ElMessage.warning(validationError);
      focusDraftValueInput();
      return;
    }

    row.value = row.value.trim();
    createdValues.value.unshift({
      ...cloneEditableValue(row),
      _isDraft: false,
    });
    draftValue.value = null;
  };

  const handleCancelDraftValue = () => {
    draftValue.value = null;
  };

  const handleDeleteValue = (row: EditableColumnValue) => {
    if (savingValues.value) return;
    if (row._isDraft) {
      handleCancelDraftValue();
      return;
    }
    const createdIndex = createdValues.value.indexOf(row);
    if (createdIndex >= 0) {
      createdValues.value.splice(createdIndex, 1);
      return;
    }
    if (row.id) {
      pendingDeletedIds.value.add(row.id);
      dirtyValueMap.value.delete(row.id);
      columnValues.value = columnValues.value.filter((item) => item.id !== row.id);
      return;
    }
  };

  // 同义词编辑
  const handleSynonymConfirm = (row: EditableColumnValue) => {
    if (savingValues.value) return;
    const normalizedInput = row._synonymInput?.trim() ?? "";
    if (!normalizedInput) {
      row._editing = false;
      return;
    }
    if (normalizedInput.length > maxValueLength.value) {
      ElMessage.warning(t("column.valueLengthExceeded", { max: maxValueLength.value }));
      row._editing = false;
      row._synonymInput = "";
      return;
    }

    if (!row.synonyms) {
      row.synonyms = [];
    }

    const duplicatedSynonym = row.synonyms.some(
      (item) => normalizeForCompare(item) === normalizeForCompare(normalizedInput),
    );
    if (duplicatedSynonym) {
      ElMessage.warning(t("column.synonymDuplicate"));
      row._editing = false;
      row._synonymInput = "";
      return;
    }
    row.synonyms.push(normalizedInput);
    markDirtyValue(row);

    row._synonymInput = "";
    row._editing = false;
  };

  const showSynonymInput = (row: EditableColumnValue) => {
    if (savingValues.value) return;
    row._editing = true;
    row._synonymInput = "";
  };

  const removeSynonym = (row: EditableColumnValue, syn: string) => {
    if (savingValues.value) return;
    if (!row.synonyms) return;
    row.synonyms = row.synonyms.filter((s) => s !== syn);
    markDirtyValue(row);
  };

  const handleSaveValues = async () => {
    const session = captureValuesSession();
    if (!session || pendingSaves.has(session.key)) return;
    if (hasDraftRow.value) {
      ElMessage.warning(t("column.finishDraftBeforeSave"));
      focusDraftValueInput();
      return;
    }

    const changedValues = [...dirtyValueMap.value.values(), ...createdValues.value].map(
      cloneEditableValue,
    );
    const deletedIds = [...pendingDeletedIds.value];
    pendingSaves.add(session.key);
    try {
      await saveColumnValues(
        session.source,
        session.table,
        session.column,
        changedValues,
        deletedIds,
      );
      if (session.isCurrent()) {
        ElMessage.success(t("common.saveSuccess"));
        valuesDialogVisible.value = false;
        resetValueDialogState();
      }
    } catch (error) {
      if (session.isCurrent()) {
        console.error("Failed to save column values:", error);
        notifyError(error, t("common.operationFailed"));
      }
    } finally {
      pendingSaves.delete(session.key);
    }
  };

  const handleValuePageChange = async (nextPage: number) => {
    if (hasDraftRow.value) {
      ElMessage.warning(t("column.finishDraftBeforeAction"));
      focusDraftValueInput();
      return;
    }
    // The pending filter starts at page one, regardless of the previous result set's pager.
    valuesPage.value = searchPending ? 1 : nextPage;
    await loadValues();
  };

  const handleValuePageSizeChange = async (nextSize: number) => {
    if (hasDraftRow.value) {
      ElMessage.warning(t("column.finishDraftBeforeAction"));
      focusDraftValueInput();
      return;
    }
    valuesPage.value = 1;
    valuesPageSize.value = nextSize;
    await loadValues();
  };

  watch([valueSearchKeyword, hasDraftRow], ([keyword, drafting], [previousKeyword]) => {
    if (!valuesDialogVisible.value) return;
    if (keyword !== previousKeyword) {
      stopValueReads();
      searchPending = true;
    }
    if (drafting) {
      clearScheduledSearch();
      return;
    }
    if (!searchPending) return;

    clearScheduledSearch();
    searchDebounceTimer = setTimeout(() => {
      searchDebounceTimer = undefined;
      if (!valuesDialogVisible.value || hasDraftRow.value || !searchPending) return;
      valuesPage.value = 1;
      void loadValues();
    }, 300);
  });

  watch(
    valuesDialogVisible,
    (visible) => {
      if (!visible) {
        editorVersion++;
        searchPending = false;
        stopValueReads();
        extractDialogVisible.value = false;
      }
    },
    { flush: "sync" },
  );

  watch([datasourceId, tableId], () => {
    stopValueReads();
    valuesDialogVisible.value = false;
    extractDialogVisible.value = false;
  });

  onBeforeUnmount(() => {
    editorVersion++;
    stopValueReads();
  });

  async function open(column: TableColumnVO) {
    if (!column.id) return;
    editorVersion++;
    stopValueReads();
    valuesDialogVisible.value = false;
    currentColumn.value = { ...column, aliases: column.aliases || [] };
    resetValueDialogState();
    await loadValues(true);
  }

  return {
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
    sampleLimit: computed(() => systemStore.columnValueSampleLimit),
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
  };
}
