<script setup lang="ts">
import { Input } from "~/components/ui/input";
import { confirm } from "~/composables/confirm";
import { computed, nextTick, ref, watch } from "vue";
import { useRoute } from "vue-router";
import { useSectionCatalog } from "~/composables/useSectionCatalog";
import { subjectKeys } from "~/api/query-keys";
import { maxCatalogPage } from "~/utils/catalog-query";
import { useQuery, useQueryClient } from "@tanstack/vue-query";
import type { FormInstance, FormRules } from "element-plus";
import { toast } from "vue-sonner";
import { LoaderCircle, Plus } from "@lucide/vue";
import { PopoverClose } from "reka-ui";
import ListToolbar from "~/components/common/ListToolbar.vue";
import SegmentedTabs from "~/components/common/SegmentedTabs.vue";
import { Button } from "~/components/ui/button";
import { subjectQuestionLink } from "./subjectQuestion";
import { Checkbox } from "~/components/ui/checkbox";
import { Empty, EmptyDescription, EmptyHeader } from "~/components/ui/empty";
import {
  Dialog,
  DialogContent,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "~/components/ui/dialog";
import { Popover, PopoverContent, PopoverTrigger } from "~/components/ui/popover";
import { Switch } from "~/components/ui/switch";
import { Textarea } from "~/components/ui/textarea";
import AliasEditor from "~/components/common/AliasEditor.vue";
import { useTableDensity } from "~/composables/responsiveTable";
import { useI18n } from "vue-i18n";
import type {
  CreateTermRequest,
  LinkTermRelationRequest,
  TableInfoVO,
  TermRelationVO,
  TermVO,
  UpdateTermRequest,
} from "~/api/subject";
import {
  createTerm,
  deleteTerm,
  getSubjectTables,
  getTermsBySubject,
  linkTermRelation,
  unlinkTermRelation,
  updateTerm,
} from "~/api/subject";
import { normalizeError, resolveErrorMessage } from "~/api/error";
import { allPages, notifyError } from "~/api/http";
import { listTableColumns, type TableColumnVO } from "~/api/column";
import { useAuthStore } from "~/stores/auth";
import { qualifiedTableName, qualifiedTermRelation } from "~/utils/table-name";

const { t } = useI18n();
const route = useRoute();
const { compactActions } = useTableDensity();
const auth = useAuthStore();
const editable = computed(() => auth.isAdmin);

interface Props {
  subjectId: string;
  /** The subject's data source, which holds every table a term relation names. */
  datasourceId?: string;
}

const props = defineProps<Props>();
const emit = defineEmits<{ refresh: [] }>();

const { filters, keyword, submitSearch, clearSearch, changePage, changeSize } =
  useSectionCatalog("term");
const client = useQueryClient();
const directory = useQuery({
  queryKey: computed(() => subjectKeys.terms(props.subjectId, filters.value)),
  staleTime: 0,
  queryFn: ({ queryKey: [, id, , { page, size, q }], signal }) =>
    getTermsBySubject(id, page, size, q || undefined, signal),
  placeholderData: (previous, query) => {
    const previousKey = query?.queryKey;
    if (!previousKey || previousKey[1] !== props.subjectId || previousKey[3].q !== filters.value.q)
      return undefined;
    return previous;
  },
  meta: { inlineError: true },
});
const unavailable = computed(
  () =>
    directory.isError.value &&
    (!editable.value || [401, 403, 404].includes(normalizeError(directory.error.value).status)),
);
const termList = computed(() =>
  unavailable.value || (!editable.value && directory.isFetching.value)
    ? []
    : (directory.data.value?.data ?? []),
);
const lastCount = ref<{ subjectId: string; q: string; total: number }>();
const total = computed(() => {
  if (unavailable.value) return 0;
  const known = lastCount.value;
  return (
    directory.data.value?.total ??
    (known?.subjectId === props.subjectId && known.q === filters.value.q ? known.total : 0)
  );
});
const loading = directory.isFetching;
const refreshTerms = () =>
  client.invalidateQueries({ queryKey: subjectKeys.termLists(props.subjectId) });
watch(
  [directory.data, loading, directory.isError, filters],
  ([data, fetching, failed, query]) => {
    if (!data || fetching || failed || directory.isPlaceholderData.value) return;
    lastCount.value = { subjectId: props.subjectId, q: query.q, total: data.total };
    const lastPage = maxCatalogPage(data.total, query.size);
    if (query.page > lastPage) changePage(lastPage, true);
  },
  { immediate: true },
);

let opener: HTMLElement | null = null;
const termDialogVisible = ref(false);
const termDialogLoading = ref(false);
const editingTerm = ref<TermVO | null>(null);
const termDialogTitle = computed(() =>
  editingTerm.value ? t("subject.editTerm") : t("subject.addTerm"),
);
const termFormRef = ref<FormInstance>();
const termFormData = ref<CreateTermRequest & { aliases: string[] }>({
  name: "",
  description: "",
  aliases: [],
});

const relationDialogVisible = ref(false);
const relationDialogLoading = ref(false);
const relationTermId = ref("");

const availableTables = ref<TableInfoVO[]>([]);
const tablePage = ref(1);
const tableTotal = ref(0);
const tableLoadingMore = ref(false);
const tableHasMore = computed(() => availableTables.value.length < tableTotal.value);
const selectedTableIds = ref<Set<string>>(new Set());
const tableLevelTableIds = ref<Set<string>>(new Set());
const selectedFieldsByTable = ref<Map<string, Set<string>>>(new Map());
const fieldSearchByTable = ref<Map<string, string>>(new Map());
const activeFieldConfigTableId = ref("");
const tableColumnsData = ref<Map<string, TableColumnVO[]>>(new Map());
const loadingTableColumns = ref<Set<string>>(new Set());
const failedTableColumns = ref<Set<string>>(new Set());
const tableSearchKeyword = ref("");
const selectedTableObjects = ref<Map<string, TableInfoVO>>(new Map());
const tableRef = ref();

const rules: FormRules = {
  name: [
    {
      required: true,
      message: t("common.required", { name: t("common.name") }),
      trigger: "blur",
    },
    { min: 1, max: 64, message: t("common.nameLengthError"), trigger: "blur" },
  ],
};

const getTermRelations = (term?: TermVO) => {
  return term?.relations || [];
};

const getTermDisplayRelations = (term: TermVO) => {
  return getTermRelations(term).slice(0, 1);
};

/** Opens the related table, and its field for a field relation, on the data source page. */
const getRelationLink = (relation: TermRelationVO) => {
  if (!editable.value || !props.datasourceId || !relation.table_name) return undefined;
  return {
    path: `/datasources/${encodeURIComponent(props.datasourceId)}/tables`,
    query: {
      table: relation.table_id,
      column: relation.entity_type === "FIELD" ? relation.field_name : undefined,
    },
  };
};

const buildRelationKey = (entityType: "TABLE" | "FIELD", tableId: string, fieldName?: string) => {
  return entityType === "TABLE" ? `TABLE:${tableId}` : `FIELD:${tableId}:${fieldName || ""}`;
};

const getExistingRelationKeys = (relations: TermRelationVO[]) => {
  const keys = new Set<string>();
  for (const relation of relations) {
    keys.add(buildRelationKey(relation.entity_type, relation.table_id, relation.field_name));
  }
  return keys;
};

const selectedTables = computed(() => {
  // Source of truth is selectedTableObjects, NOT availableTables.
  // availableTables is only a filtered view; selected tables must
  // remain in the right panel even when hidden by a search.
  return Array.from(selectedTableObjects.value.values());
});

const selectedRelationCount = computed(() => {
  let count = tableLevelTableIds.value.size;
  for (const fields of selectedFieldsByTable.value.values()) {
    count += fields.size;
  }
  return count;
});

const confirmDisabledReason = computed(() => {
  if (selectedTableIds.value.size === 0) return t("subject.selectTable");
  if (selectedRelationCount.value === 0) return t("subject.configureRelationHint");
  return "";
});

const isTableLevelEnabled = (tableId: string) => tableLevelTableIds.value.has(tableId);

const isTableColumnsLoading = (tableId: string) => loadingTableColumns.value.has(tableId);

const fieldTabs = computed(() =>
  selectedTables.value.map((table) => ({
    key: table.id,
    label: qualifiedTableName(table),
    badge: selectedFieldsByTable.value.get(table.id)?.size ?? 0,
  })),
);

const getFieldSearch = (tableId: string) => {
  return fieldSearchByTable.value.get(tableId) || "";
};

const setFieldSearch = (tableId: string, keyword: string) => {
  fieldSearchByTable.value.set(tableId, keyword);
};

const getFilteredColumnsByTable = (tableId: string) => {
  const columns = tableColumnsData.value.get(tableId) || [];
  const keyword = getFieldSearch(tableId).trim().toLowerCase();
  if (!keyword) return columns;
  return columns.filter(
    (col) =>
      col.name.toLowerCase().includes(keyword) ||
      (col.aliases || []).some((alias) => alias.toLowerCase().includes(keyword)),
  );
};

const getFieldEmptyTextByTable = (tableId: string) => {
  if (failedTableColumns.value.has(tableId)) return t("subject.fieldsLoadFailed");
  const allColumns = tableColumnsData.value.get(tableId) || [];
  const filteredColumns = getFilteredColumnsByTable(tableId);
  if (getFieldSearch(tableId) && filteredColumns.length === 0) return t("subject.noSearchResults");
  if (allColumns.length === 0) return t("subject.noFieldsInTable");
  return "";
};

const resetRelationEditorState = () => {
  selectedTableIds.value = new Set();
  selectedTableObjects.value = new Map();
  tableLevelTableIds.value = new Set();
  selectedFieldsByTable.value = new Map();
  fieldSearchByTable.value = new Map();
  activeFieldConfigTableId.value = "";
  tableSearchKeyword.value = "";
};

const isSyncingSelection = ref(false);

const syncTableSelectionVisual = async () => {
  await nextTick();
  if (!tableRef.value) return;
  const previouslySyncing = isSyncingSelection.value;
  isSyncingSelection.value = true;
  try {
    tableRef.value.clearSelection();
    for (const row of availableTables.value) {
      if (selectedTableIds.value.has(row.id)) {
        // Refresh the stored object with latest table info from search results
        selectedTableObjects.value.set(row.id, row);
        tableRef.value.toggleRowSelection(row, true);
      }
    }
  } finally {
    isSyncingSelection.value = previouslySyncing;
  }
};

const handleSelectionChange = (rows: TableInfoVO[]) => {
  if (isSyncingSelection.value) return;
  const newIds = new Set(rows.map((r) => r.id));

  // Add newly selected tables
  for (const row of rows) {
    const id = row.id;
    if (!selectedTableIds.value.has(id)) {
      selectedTableIds.value.add(id);
      selectedTableObjects.value.set(id, row);
      tableLevelTableIds.value.add(id);
      if (!selectedFieldsByTable.value.has(id)) {
        selectedFieldsByTable.value.set(id, new Set());
      }
      if (!activeFieldConfigTableId.value) {
        activeFieldConfigTableId.value = id;
      }
      loadColumnsForTable(id);
    }
  }

  // Remove deselected tables — but ONLY when they are visible in the
  // current table list. Tables hidden by a search filter are preserved.
  for (const id of selectedTableIds.value) {
    if (!newIds.has(id)) {
      const isVisible = availableTables.value.some((t) => t.id === id);
      if (!isVisible) continue;
      selectedTableIds.value.delete(id);
      selectedTableObjects.value.delete(id);
      tableLevelTableIds.value.delete(id);
      selectedFieldsByTable.value.delete(id);
      fieldSearchByTable.value.delete(id);
      if (activeFieldConfigTableId.value === id) {
        activeFieldConfigTableId.value = rows[0]?.id || "";
      }
    }
  }
};

const handleRowClick = (row: TableInfoVO) => {
  tableRef.value?.toggleRowSelection(row);
};

const handleToggleTableLevel = (tableId: string, enabled: boolean) => {
  if (enabled) {
    tableLevelTableIds.value.add(tableId);
  } else {
    tableLevelTableIds.value.delete(tableId);
  }
};

const handleFieldChange = (tableId: string, field: string, checked: boolean) => {
  const fields = selectedFieldsByTable.value.get(tableId)!;
  if (checked) fields.add(field);
  else fields.delete(field);
  if (fields.size > 0) {
    tableLevelTableIds.value.delete(tableId);
  }
};

const handleFieldConfigTableChange = async (tableId: string) => {
  activeFieldConfigTableId.value = tableId;
  await loadColumnsForTable(tableId);
};

const handleOpenTermDialog = (term?: TermVO) => {
  if (term) {
    editingTerm.value = term;
    termFormData.value = {
      name: term.name,
      description: term.description || "",
      aliases: term.aliases ? [...term.aliases] : [],
    };
  } else {
    editingTerm.value = null;
    termFormData.value = { name: "", description: "", aliases: [] };
  }
  opener = document.activeElement instanceof HTMLElement ? document.activeElement : null;
  termDialogVisible.value = true;
};

const handleCloseTermDialog = () => {
  termFormRef.value?.clearValidate();
  termDialogVisible.value = false;
};

const handleSubmitTerm = async () => {
  try {
    const valid = await termFormRef.value?.validate();
    if (!valid) return;

    termDialogLoading.value = true;

    if (editingTerm.value) {
      const updateData: UpdateTermRequest = {
        name: termFormData.value.name,
        description: termFormData.value.description,
        aliases: termFormData.value.aliases,
      };
      await updateTerm(editingTerm.value.id, updateData);
      toast.success(t("subject.updateTermSuccess"));
    } else {
      await createTerm(props.subjectId, termFormData.value);
      toast.success(t("subject.addTermSuccess"));
    }

    handleCloseTermDialog();
    emit("refresh");
  } catch (error) {
    console.error("Submit term failed:", error);
    notifyError(error, t("common.operationFailed"));
  } finally {
    termDialogLoading.value = false;
  }
};

const handleDeleteTerm = async (term: TermVO) => {
  const accepted = await confirm({
    title: t("subject.removeTermConfirm", { name: term.name }),
    confirmText: t("common.delete"),
    tone: "danger",
  });
  if (!accepted) return;
  try {
    await deleteTerm(term.id);
    toast.success(t("subject.deleteTermSuccess"));
    emit("refresh");
  } catch (error) {
    console.error("Failed to delete term:", error);
    notifyError(error, t("common.operationFailed"));
  }
};

const loadTablesForRelation = async (append: boolean) => {
  if (tableLoadingMore.value) return;
  tableLoadingMore.value = true;
  try {
    const pageToLoad = append ? tablePage.value + 1 : 1;
    const res = await getSubjectTables(
      props.subjectId,
      pageToLoad,
      50,
      tableSearchKeyword.value.trim() || undefined,
    );
    if (append) {
      availableTables.value = [...availableTables.value, ...(res.data ?? [])];
    } else {
      availableTables.value = res.data ?? [];
    }
    tablePage.value = pageToLoad;
    tableTotal.value = res.total ?? 0;
  } catch (error) {
    console.error("Failed to load subject tables:", error);
    notifyError(error, t("common.loadFailed"));
  } finally {
    tableLoadingMore.value = false;
  }
};

const handleTableSearch = async () => {
  if (relationDialogLoading.value || tableLoadingMore.value) return;
  relationDialogLoading.value = true;
  tablePage.value = 1;
  // Guard selection state while replacing the table list — the el-table
  // fires selection-change during the data swap and would otherwise
  // clear previously-selected tables that are not in the search results.
  isSyncingSelection.value = true;
  try {
    await loadTablesForRelation(false);
    // Re-apply checkmarks for previously selected tables that still appear
    await syncTableSelectionVisual();
  } catch (error) {
    console.error("Failed to search tables:", error);
    notifyError(error, t("common.loadFailed"));
  } finally {
    isSyncingSelection.value = false;
    relationDialogLoading.value = false;
  }
};

const handleTableListScroll = (event: Event) => {
  const target = event.target as HTMLElement;
  const { scrollTop, scrollHeight, clientHeight } = target;
  if (
    scrollHeight - scrollTop - clientHeight < 150 &&
    tableHasMore.value &&
    !tableLoadingMore.value
  ) {
    loadTablesForRelation(true);
  }
};

const handleOpenAddRelationDialog = async (term: TermVO) => {
  relationTermId.value = term.id;
  resetRelationEditorState();

  try {
    relationDialogLoading.value = true;
    tablePage.value = 1;
    tableTotal.value = 0;
    availableTables.value = [];
    await loadTablesForRelation(false);
    opener = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    relationDialogVisible.value = true;
  } catch (error) {
    console.error("Failed to load subject tables:", error);
    notifyError(error, t("common.loadFailed"));
  } finally {
    relationDialogLoading.value = false;
  }
};

const loadColumnsForTable = async (tableId: string) => {
  const datasourceId = props.datasourceId;
  if (tableColumnsData.value.has(tableId) || !datasourceId) return;

  try {
    loadingTableColumns.value.add(tableId);
    failedTableColumns.value.delete(tableId);
    const columns = await allPages((page) => listTableColumns(datasourceId, tableId, page, 100));
    tableColumnsData.value.set(tableId, columns);
  } catch {
    failedTableColumns.value.add(tableId);
  } finally {
    loadingTableColumns.value.delete(tableId);
  }
};

const handleSubmitRelation = async () => {
  if (selectedTableIds.value.size === 0) {
    toast.warning(t("subject.selectTable"));
    return;
  }

  try {
    relationDialogLoading.value = true;

    const existingKeys = getExistingRelationKeys(
      termList.value.find((t) => t.id === relationTermId.value)?.relations || [],
    );
    const payloads: LinkTermRelationRequest[] = [];
    let totalIntentCount = 0;

    for (const tableId of selectedTableIds.value) {
      if (tableLevelTableIds.value.has(tableId)) {
        totalIntentCount++;
        const key = buildRelationKey("TABLE", tableId);
        if (!existingKeys.has(key)) {
          payloads.push({
            entity_type: "TABLE",
            table_id: tableId,
          });
        }
      }

      const fields = selectedFieldsByTable.value.get(tableId) || new Set();
      for (const fieldName of fields) {
        totalIntentCount++;
        const key = buildRelationKey("FIELD", tableId, fieldName);
        if (!existingKeys.has(key)) {
          payloads.push({
            entity_type: "FIELD",
            table_id: tableId,
            field_name: fieldName,
          });
        }
      }
    }

    const skippedCount = totalIntentCount - payloads.length;

    if (payloads.length === 0) {
      toast.warning(t("subject.relationAlreadyExists"));
      relationDialogLoading.value = false;
      return;
    }

    await Promise.all(payloads.map((body) => linkTermRelation(relationTermId.value, body)));

    toast.success(
      t("subject.addRelationResult", {
        added: payloads.length,
        skipped: skippedCount,
      }),
    );

    await refreshTerms();
    resetRelationEditorState();
    relationDialogVisible.value = false;
  } catch (error) {
    console.error("Failed to add relations:", error);
    notifyError(error, t("common.operationFailed"));
  } finally {
    relationDialogLoading.value = false;
  }
};

const handleRemoveRelation = async (termId: string, relation: TermRelationVO) => {
  const accepted = await confirm({
    title: t("subject.removeRelationConfirm"),
    confirmText: t("common.delete"),
    tone: "danger",
  });
  if (!accepted) return;
  try {
    await unlinkTermRelation(termId, relation.id);
    toast.success(t("subject.removeRelationSuccess"));
    await refreshTerms();
  } catch (error) {
    console.error("Failed to remove relation:", error);
    notifyError(error, t("common.operationFailed"));
  }
};
</script>

<template>
  <div class="section-catalog">
    <DataTableShell
      catalog
      :viewport-label="t('subjectWorkspace.assets.terms')"
      :viewport-key="filters.q"
      :loading="loading"
      :total="total"
      :page="filters.page"
      :page-size="filters.size"
      @page-change="changePage"
      @page-size-change="changeSize"
    >
      <template #toolbar>
        <ListToolbar
          v-model="keyword"
          catalog
          :placeholder="t('common.search')"
          @search="submitSearch(directory.refetch)"
          @clear="clearSearch(directory.refetch)"
        >
          <template #actions>
            <Button v-if="editable" type="button" variant="outline" @click="handleOpenTermDialog()">
              <Plus :size="16" aria-hidden="true" />
              {{ t("subject.addTerm") }}
            </Button>
          </template>
        </ListToolbar>
      </template>
      <div
        v-if="directory.isError.value"
        role="status"
        class="flex flex-wrap items-center justify-between gap-2 p-3"
      >
        {{ resolveErrorMessage(normalizeError(directory.error.value), t("common.loadFailed")) }}
        <Button type="button" variant="outline" :disabled="loading" @click="directory.refetch()">
          <LoaderCircle v-if="loading" class="motion-safe:animate-spin" aria-hidden="true" />
          {{ t("common.refresh") }}
        </Button>
      </div>
      <el-table
        v-if="!directory.isError.value || termList.length"
        :data="termList"
        :inert="directory.isPlaceholderData.value"
        class="console-responsive-table console-list-table"
      >
        <!-- @vue-generic {TermVO} -->
        <el-table-column prop="name" :label="t('common.name')" min-width="180">
          <template #default="{ row }">
            <ListIdentityCell
              :label="row.name"
              :to="
                editable ? undefined : { path: route.path, query: { ...route.query, term: row.id } }
              "
              :on-open="editable ? () => handleOpenTermDialog(row) : undefined"
            />
          </template>
        </el-table-column>
        <!-- @vue-generic {TermVO} -->
        <el-table-column :label="t('common.aliases')" width="180">
          <template #default="{ row }">
            <AliasOverflowCell
              :aliases="row.aliases"
              :owner-name="row.name"
              :max-visible="2"
              :editable="editable"
              @edit="handleOpenTermDialog(row)"
            />
          </template>
        </el-table-column>
        <el-table-column prop="description" :label="t('common.description')" min-width="240">
          <template #default="{ row }"><ListCellText :value="row.description" /></template>
        </el-table-column>
        <!-- @vue-generic {TermVO} -->
        <el-table-column :label="t('subject.linkedEntities')" width="160">
          <template #default="{ row }">
            <template v-if="getTermRelations(row).length > 0">
              <div class="flex min-w-0 items-center gap-1">
                <span
                  v-for="rel in getTermDisplayRelations(row)"
                  :key="rel.id"
                  class="flex min-w-0 font-mono text-xs"
                >
                  <RouterLink
                    v-if="getRelationLink(rel)"
                    class="relation-link truncate"
                    :to="getRelationLink(rel)!"
                    :title="qualifiedTermRelation(rel)"
                    >{{ qualifiedTermRelation(rel) }}</RouterLink
                  >
                  <span v-else class="truncate" :title="qualifiedTermRelation(rel)">{{
                    qualifiedTermRelation(rel)
                  }}</span>
                </span>

                <Popover>
                  <PopoverTrigger as-child>
                    <Button type="button" variant="link" size="sm">
                      {{
                        getTermRelations(row).length > 1
                          ? `+${getTermRelations(row).length - 1}`
                          : t("common.detail")
                      }}
                      <span class="sr-only">{{ t("subject.linkedEntities") }} {{ row.name }}</span>
                    </Button>
                  </PopoverTrigger>
                  <PopoverContent
                    side="bottom"
                    class="w-[min(340px,calc(100vw-2rem))]"
                    :aria-label="`${t('subject.linkedEntities')} ${row.name}`"
                  >
                    <div class="chip-detail-card">
                      <div class="chip-detail-header">
                        <div>
                          <div class="chip-detail-title">{{ t("subject.linkedEntities") }}</div>
                          <div class="chip-detail-meta">{{ row.name }}</div>
                        </div>
                        <PopoverClose v-if="editable" as-child>
                          <Button
                            type="button"
                            variant="link"
                            size="sm"
                            @click="handleOpenAddRelationDialog(row)"
                          >
                            {{ t("subject.addRelation") }}
                          </Button>
                        </PopoverClose>
                      </div>
                      <div class="space-y-1 max-h-60 overflow-y-auto">
                        <div
                          v-for="rel in getTermRelations(row)"
                          :key="rel.id"
                          class="flex items-center justify-between gap-2 py-1"
                        >
                          <div class="flex items-center gap-1.5 min-w-0">
                            <span class="shrink-0 text-xs text-[var(--ink-secondary)]">
                              {{
                                rel.entity_type === "TABLE"
                                  ? t("subject.tableLevel")
                                  : t("subject.fieldLevel")
                              }}
                            </span>
                            <RouterLink
                              v-if="getRelationLink(rel)"
                              class="relation-link truncate text-xs"
                              :to="getRelationLink(rel)!"
                              :title="qualifiedTermRelation(rel)"
                              >{{ qualifiedTermRelation(rel) }}</RouterLink
                            >
                            <span
                              v-else
                              class="text-xs truncate"
                              :title="qualifiedTermRelation(rel)"
                              >{{ qualifiedTermRelation(rel) }}</span
                            >
                          </div>
                          <Button
                            v-if="editable"
                            type="button"
                            variant="link-destructive"
                            size="sm"
                            @click="handleRemoveRelation(row.id, rel)"
                          >
                            {{ t("common.remove") }}
                          </Button>
                        </div>
                      </div>
                    </div>
                  </PopoverContent>
                </Popover>
              </div>
            </template>
            <span v-else class="text-[var(--ep-text-color-placeholder)]">-</span>
          </template>
        </el-table-column>
        <!-- @vue-generic {TermVO} -->
        <el-table-column
          class-name="console-action-column"
          fixed="right"
          :label="t('common.actions')"
          :width="!editable ? 108 : compactActions ? 76 : 200"
          align="right"
        >
          <template #default="{ row }">
            <ListRowActions
              v-if="editable"
              :actions="[
                {
                  label: t('subject.addRelation'),
                  run: () => handleOpenAddRelationDialog(row),
                  inline: true,
                },
                { label: t('common.edit'), run: () => handleOpenTermDialog(row), inline: true },
                { label: t('common.delete'), run: () => handleDeleteTerm(row), danger: true },
              ]"
            />
            <RouterLink
              v-else
              :to="subjectQuestionLink(subjectId, 'term', row.id)"
              class="surface-link"
              :aria-label="t('subjectWorkspace.overview.askAbout', { name: row.name })"
            >
              {{ t("subjectWorkspace.overview.askTerm") }}
            </RouterLink>
          </template>
        </el-table-column>
        <template #empty>
          <Empty>
            <EmptyHeader>
              <EmptyDescription>
                {{ t(filters.q ? "common.noSearchResults" : "subject.noTerms") }}
              </EmptyDescription>
            </EmptyHeader>
          </Empty>
        </template>
      </el-table>
    </DataTableShell>

    <Dialog :open="termDialogVisible" @update:open="handleCloseTermDialog">
      <DialogContent
        :aria-describedby="undefined"
        class="max-h-[92dvh] w-[calc(100%-2rem)] max-w-[600px] overflow-y-auto p-4 sm:p-5"
        @pointer-down-outside.prevent
        @close-auto-focus.prevent="opener?.focus()"
      >
        <DialogHeader class="pr-5 text-left">
          <DialogTitle>{{ termDialogTitle }}</DialogTitle>
        </DialogHeader>
        <el-form
          ref="termFormRef"
          :model="termFormData"
          :rules="rules"
          label-position="top"
          @submit.prevent
        >
          <el-form-item :label="t('common.name')" prop="name">
            <Input
              v-model="termFormData.name"
              :placeholder="t('common.placeholder.name')"
              maxlength="64"
            /><span class="ml-auto text-xs tabular-nums text-text-muted"
              >{{ termFormData.name?.length ?? 0 }} / 64</span
            >
          </el-form-item>
          <el-form-item :label="t('common.aliases')">
            <AliasEditor v-model="termFormData.aliases" />
          </el-form-item>
          <el-form-item :label="t('common.description')">
            <Textarea
              v-model="termFormData.description"
              :aria-label="t('common.description')"
              :placeholder="t('common.placeholder.description')"
              :rows="3"
              maxlength="500"
            />
          </el-form-item>
        </el-form>
        <DialogFooter>
          <Button type="button" variant="outline" @click="handleCloseTermDialog">
            {{ t("common.cancel") }}
          </Button>
          <Button type="button" :disabled="termDialogLoading" @click="handleSubmitTerm">
            <LoaderCircle
              v-if="termDialogLoading"
              class="motion-safe:animate-spin"
              aria-hidden="true"
            />
            {{ editingTerm ? t("common.update") : t("common.create") }}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>

    <Dialog v-model:open="relationDialogVisible">
      <DialogContent
        :aria-describedby="undefined"
        class="max-h-[92dvh] w-[calc(100%-2rem)] max-w-[820px] overflow-y-auto p-4 sm:p-5"
        @pointer-down-outside.prevent
        @close-auto-focus.prevent="opener?.focus()"
      >
        <DialogHeader class="pr-5 text-left">
          <DialogTitle>{{ t("subject.addRelation") }}</DialogTitle>
        </DialogHeader>
        <div v-loading="relationDialogLoading" class="min-w-0">
          <div class="grid grid-cols-1 gap-4 lg:grid-cols-2">
            <section class="relation-panel">
              <div class="relation-panel-header">
                <Input
                  v-model="tableSearchKeyword"
                  :placeholder="t('subject.searchTable')"
                  :aria-label="t('subject.searchTable')"
                  type="search"
                  @keydown.enter.prevent="handleTableSearch"
                  @search="handleTableSearch"
                />
              </div>
              <div class="max-h-[240px] overflow-y-auto" @scroll.passive="handleTableListScroll">
                <el-table
                  ref="tableRef"
                  :data="availableTables"
                  row-key="id"
                  class="console-responsive-table !border-0"
                  :header-cell-style="{
                    background: 'transparent',
                    color: 'var(--ep-text-color-secondary)',
                    borderBottom: '1px solid var(--ep-border-color-lighter)',
                  }"
                  @selection-change="handleSelectionChange"
                  @row-click="handleRowClick"
                >
                  <el-table-column type="selection" width="42" />
                  <el-table-column prop="name" :label="t('common.name')" min-width="140">
                    <template #default="{ row }">
                      <span
                        class="font-medium text-[var(--ep-text-color-primary)]"
                        :title="row.name"
                      >
                        {{ row.name }}
                      </span>
                    </template>
                  </el-table-column>
                  <el-table-column :label="t('common.schema')" width="125">
                    <template #default="{ row }">
                      <ListCellText :value="row.schema" mono />
                    </template>
                  </el-table-column>
                </el-table>
                <div
                  v-if="!relationDialogLoading && !tableLoadingMore && availableTables.length === 0"
                  class="py-6 text-center text-xs text-[var(--ep-text-color-placeholder)]"
                >
                  {{ tableSearchKeyword ? t("subject.noSearchResults") : t("subject.noTables") }}
                </div>
                <div
                  v-if="tableLoadingMore"
                  class="py-3 text-center text-xs text-[var(--ep-text-color-placeholder)]"
                >
                  {{ t("common.loading") }}...
                </div>
              </div>
            </section>

            <section class="relation-panel">
              <div class="relation-panel-header">
                <span class="text-sm font-semibold text-[var(--ep-text-color-primary)]">{{
                  t("subject.fieldConfig")
                }}</span>
                <span class="text-xs text-[var(--ink-secondary)]">
                  {{ selectedTables.length }} {{ t("common.selectedItems") }}
                </span>
              </div>
              <Empty v-if="!selectedTables.length" class="min-h-[280px]">
                <EmptyHeader>
                  <EmptyDescription>{{ t("subject.selectTable") }}</EmptyDescription>
                </EmptyHeader>
              </Empty>
              <div v-else class="flex min-h-[280px] flex-col gap-3 p-3">
                <SegmentedTabs
                  :model-value="activeFieldConfigTableId"
                  :tabs="fieldTabs"
                  :aria-label="t('subject.fieldConfig')"
                  @update:model-value="handleFieldConfigTableChange"
                />

                <template v-for="table in selectedTables" :key="table.id">
                  <div v-if="table.id === activeFieldConfigTableId" class="space-y-3">
                    <label class="flex items-center gap-2 text-sm">
                      <Switch
                        :model-value="isTableLevelEnabled(table.id)"
                        :aria-label="t('subject.tableLevelRelation')"
                        @update:model-value="handleToggleTableLevel(table.id, $event === true)"
                      />
                      {{ t("subject.tableLevelRelation") }}
                    </label>

                    <ListToolbar
                      catalog
                      :model-value="getFieldSearch(table.id)"
                      :placeholder="t('subject.searchField')"
                      @update:model-value="setFieldSearch(table.id, $event)"
                    />

                    <div
                      v-loading="isTableColumnsLoading(table.id)"
                      class="max-h-52 overflow-y-auto"
                    >
                      <div class="grid grid-cols-1 gap-2 md:grid-cols-2">
                        <label
                          v-for="column in getFilteredColumnsByTable(table.id)"
                          :key="column.name"
                          class="flex min-h-10 cursor-pointer items-center gap-2 px-3 py-2 hover:bg-accent"
                        >
                          <Checkbox
                            :model-value="selectedFieldsByTable.get(table.id)!.has(column.name)"
                            :aria-label="column.name"
                            @update:model-value="
                              handleFieldChange(table.id, column.name, $event === true)
                            "
                          />
                          <span class="truncate" :title="column.name">{{ column.name }}</span>
                        </label>
                      </div>
                      <div
                        v-if="getFilteredColumnsByTable(table.id).length === 0"
                        class="py-6 text-center text-xs text-[var(--ep-text-color-placeholder)]"
                        :role="failedTableColumns.has(table.id) ? 'alert' : undefined"
                      >
                        {{ getFieldEmptyTextByTable(table.id) }}
                        <Button
                          v-if="
                            failedTableColumns.has(table.id) && !isTableColumnsLoading(table.id)
                          "
                          type="button"
                          variant="link"
                          @click="loadColumnsForTable(table.id)"
                        >
                          {{ t("subject.retryFields") }}
                        </Button>
                      </div>
                    </div>
                  </div>
                </template>
              </div>
            </section>
          </div>
        </div>
        <DialogFooter class="sm:items-center">
          <Button type="button" variant="outline" @click="relationDialogVisible = false">
            {{ t("common.cancel") }}
          </Button>
          <p v-if="confirmDisabledReason" class="text-xs text-muted-foreground">
            {{ confirmDisabledReason }}
          </p>
          <Button
            type="button"
            :disabled="relationDialogLoading || !!confirmDisabledReason"
            @click="handleSubmitRelation"
          >
            <LoaderCircle
              v-if="relationDialogLoading"
              class="motion-safe:animate-spin"
              aria-hidden="true"
            />
            {{ t("common.confirm") }}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  </div>
</template>

<style scoped>
.relation-panel {
  display: flex;
  min-width: 0;
  flex-direction: column;
  overflow: hidden;
  border: 1px solid var(--ep-border-color-lighter);
  border-radius: var(--radius-panel);
}

.relation-link {
  color: var(--brand-link);
}
.relation-link:hover {
  text-decoration: underline;
}

.relation-panel-header {
  display: flex;
  min-height: 48px;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 8px 12px;
  border-bottom: 1px solid var(--ep-border-color-lighter);
}
</style>
