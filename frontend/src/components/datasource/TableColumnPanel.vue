<script setup lang="ts">
import { Info, Search } from "@lucide/vue";
import { useQueryClient } from "@tanstack/vue-query";
import type { InputInstance } from "element-plus";
import { computed, nextTick, ref, useTemplateRef, watch } from "vue";
import { useI18n } from "vue-i18n";
import { useRoute, useRouter } from "vue-router";
import type { TableColumnVO } from "~/api/column";
import { normalizeError } from "~/api/http";
import { tableInfoKeys } from "~/api/query-keys";
import type { TableInfoVO } from "~/api/tableinfo";
import ColumnDescriptionCell from "~/components/datasource/ColumnDescriptionCell.vue";
import { Alert, AlertDescription, AlertTitle } from "~/components/ui/alert";
import { Button } from "~/components/ui/button";
import { formatDateTime } from "~/composables/datetime";
import { useTableColumns } from "~/composables/useDatasourceTables";
import { useQueryField } from "~/composables/useWorkspaceRoute";

const PAGE_SIZE = 20;

const props = defineProps<{
  datasourceId: string;
  datasourceName: string;
  table: TableInfoVO;
  removing?: boolean;
}>();
const emit = defineEmits<{ sync: []; edit: []; remove: [] }>();

const { t } = useI18n();
const queryClient = useQueryClient();
const columnsQuery = useTableColumns(
  () => props.datasourceId,
  () => props.table.id,
);
const metadataDialog = useTemplateRef<{
  open: (column: TableColumnVO, session: number) => void;
}>("metadata");
const columnSearch = useTemplateRef<InputInstance>("columnSearch");
const valuesDialog = useTemplateRef<{ open: (column: TableColumnVO) => void }>("values");
const columnPanel = useTemplateRef<HTMLElement>("columnPanel");

function focusPanel() {
  columnPanel.value?.focus({ preventScroll: true });
}
defineExpose({ focus: focusPanel });

const route = useRoute();
const router = useRouter();
const descriptionField = computed(() =>
  typeof route.query.fieldDescription === "string" ? route.query.fieldDescription : "",
);
const descriptionReturnKey = "datagroupFieldDescriptionReturn";
/** Name of the field a shared `?column=` link points at. */
const linkField = computed(() =>
  typeof route.query.column === "string" ? route.query.column : "",
);

function locationWithout(key: "fieldDescription" | "column") {
  const query = { ...route.query };
  delete query[key];
  return { path: route.path, query, hash: route.hash };
}

async function clearUnavailableDescription() {
  await router.replace({
    ...locationWithout("fieldDescription"),
    state: { [descriptionReturnKey]: null },
  });
  focusPanel();
}

async function clearUnavailableColumnLink() {
  await router.replace(locationWithout("column"));
  focusPanel();
}

function toggleDescription(column: TableColumnVO, open: boolean) {
  const key = column.id ?? column.name;
  if (open) {
    if (descriptionField.value === key) return;
    void router.push({
      query: { ...route.query, column: undefined, fieldDescription: key },
      hash: route.hash,
      state: { [descriptionReturnKey]: route.fullPath },
    });
  } else if (descriptionField.value === key) {
    const location = locationWithout("fieldDescription");
    const returnPath = router.resolve(location).fullPath;
    const history = router.options.history.state;

    // Pop only an entry this reader opened. A pasted URL has no such entry.
    if (history[descriptionReturnKey] === returnPath && history.back === returnPath) router.back();
    else void router.replace({ ...location, state: { [descriptionReturnKey]: null } });
  }
}

const sectionQuery = useQueryField("section");
const section = computed({
  get: () =>
    ["governance", "values"].includes(sectionQuery.value) ? sectionQuery.value : "structure",
  set: (value: string) => {
    sectionQuery.value = value === "structure" ? "" : value;
  },
});
const sections = computed(() => [
  { key: "structure", label: t("column.sections.structure") },
  { key: "governance", label: t("column.sections.governance") },
  { key: "values", label: t("column.valueMatching") },
]);

// A completed access denial overrides the last successful list. Keep the normal
// cached view during background refreshes and unrelated transient failures.
const columnsDenied = computed(
  () => columnsQuery.isError.value && normalizeError(columnsQuery.error.value).status === 403,
);
const columns = computed(() => (columnsDenied.value ? [] : (columnsQuery.data.value ?? [])));
const columnsRefreshFailed = computed(
  () => columnsQuery.isError.value && !columnsDenied.value && columnsQuery.data.value !== undefined,
);

async function retryColumns() {
  const { datasourceId, table } = props;
  const { isSuccess } = await columnsQuery.refetch();
  await nextTick();
  if (
    isSuccess &&
    props.datasourceId === datasourceId &&
    props.table.id === table.id &&
    document.activeElement === document.body
  ) {
    columnSearch.value?.focus();
  }
}
const linkedDescription = computed(() => {
  const field = descriptionField.value;
  if (!field) return;
  return columns.value.find(
    (column) => (column.id ?? column.name) === field && Boolean(column.description?.trim()),
  );
});
const descriptionLinkUnavailable = computed(
  () =>
    !!descriptionField.value &&
    columnsQuery.isSuccess.value &&
    !columnsQuery.isFetching.value &&
    !linkedDescription.value,
);
const linkedColumn = computed(() =>
  linkField.value ? columns.value.find((column) => column.name === linkField.value) : undefined,
);
const columnLinkUnavailable = computed(
  () =>
    !!linkField.value &&
    columnsQuery.isSuccess.value &&
    !columnsQuery.isFetching.value &&
    !linkedColumn.value,
);
const primaryKeys = computed(() =>
  columns.value.filter((column) => column.primary_key).map((column) => column.name),
);
const qualifiedName = computed(() =>
  props.table.schema ? `${props.table.schema}.${props.table.name}` : props.table.name,
);
const updatedAt = computed(() => props.table.updated_at ?? props.table.created_at);

const keyword = ref("");
const page = ref(1);
const filteredColumns = computed(() => {
  const query = keyword.value.trim().toLowerCase();
  if (!query) return columns.value;
  return columns.value.filter((column) =>
    [column.name, column.description, ...(column.aliases ?? [])].some((text) =>
      text?.toLowerCase().includes(query),
    ),
  );
});
const pagedColumns = computed(() =>
  filteredColumns.value.slice((page.value - 1) * PAGE_SIZE, page.value * PAGE_SIZE),
);
const descriptionPage = computed(() => {
  const column = linkedDescription.value;
  if (!column || section.value === "values") return;

  const index = filteredColumns.value.indexOf(column);
  return index < 0 ? undefined : Math.floor(index / PAGE_SIZE) + 1;
});
// History may reopen a valid reader after the user has narrowed the table.
// Read the same loaded field without changing which rows the filter shows.
const descriptionOutsideGrid = computed(() =>
  section.value !== "values" && descriptionPage.value === undefined
    ? linkedDescription.value
    : undefined,
);
// 加载中不给空状态文案，避免“暂无列”透过 loading 遮罩露出来
const emptyText = computed(() => {
  if (columnsQuery.isPending.value) return "";
  return keyword.value ? t("tableInfo.noMatch") : t("column.emptyList");
});
const fieldListStatus = computed(() => {
  let message: string;
  if (columnsQuery.isFetching.value) message = t("common.loading");
  else if (columnsDenied.value) message = t("common.noPermission");
  else if (columnsQuery.isError.value) message = t("common.loadFailed");
  else if (!filteredColumns.value.length) message = emptyText.value;
  else message = t("common.total", { total: filteredColumns.value.length });

  return message ? `${t("tableInfo.columnTotal")}: ${message}` : "";
});

watch(keyword, () => (page.value = 1));
watch(
  () => props.table.id,
  () => {
    keyword.value = "";
    page.value = 1;
  },
);
// 刷新后字段变少时，停在已不存在的页码上会显示空表
watch(filteredColumns, (list) => {
  const lastPage = Math.max(1, Math.ceil(list.length / PAGE_SIZE));
  if (page.value > lastPage) page.value = lastPage;
});

// The reader attaches to a rendered field row. Resolve a shared URL against
// this table's already loaded fields before trying to open an off-page row.
watch(
  descriptionPage,
  (target) => {
    if (target !== undefined) page.value = target;
  },
  { immediate: true, flush: "post" },
);

// Reveal a linked field once per table and name: clear a search that hides it, turn to its
// page, scroll its row into view and focus its name unless focus is already placed.
let revealedLink = "";
watch(
  linkedColumn,
  async (column) => {
    if (!linkField.value) revealedLink = "";
    const link = column ? JSON.stringify([props.table.id, column.name]) : "";
    if (!column || link === revealedLink) return;
    revealedLink = link;
    if (!filteredColumns.value.includes(column)) {
      keyword.value = "";
      await nextTick();
    }
    const index = filteredColumns.value.indexOf(column);
    if (index < 0) return;
    page.value = Math.floor(index / PAGE_SIZE) + 1;
    await nextTick();
    const row = columnPanel.value?.querySelector<HTMLElement>("tr.column-link-target");
    row?.scrollIntoView({ block: "center" });
    if (document.activeElement === document.body) {
      row?.querySelector<HTMLElement>(".identity-label")?.focus({ preventScroll: true });
    }
  },
  { immediate: true, flush: "post" },
);

type MetadataTarget = { datasourceId: string; tableId: string; session: number };
let session = 0;
let metadataReturn:
  | (MetadataTarget & {
      columnId: string | undefined;
      opener: Element | null;
      closed: boolean;
      refreshed: boolean;
    })
  | undefined;

function restoreMetadataFocus() {
  const target = metadataReturn;
  if (!target?.closed || !target.refreshed) return;
  metadataReturn = undefined;
  if (
    target.datasourceId !== props.datasourceId ||
    target.tableId !== props.table.id ||
    !target.columnId ||
    pagedColumns.value.some((column) => column.id === target.columnId)
  ) {
    return;
  }

  // The default dialog focus return is correct while the original row survives.
  // If it vanished, only move focus that was lost or left on its recycled element.
  const active = document.activeElement;
  if (active === document.body || active === target.opener) columnSearch.value?.focus();
}

async function refreshColumns(target: MetadataTarget) {
  await queryClient.invalidateQueries({
    queryKey: tableInfoKeys.table(target.datasourceId, target.tableId),
  });
  await nextTick();
  if (metadataReturn?.session !== target.session) return;
  metadataReturn.refreshed = true;
  restoreMetadataFocus();
}

function metadataClosed(closedSession: number) {
  if (metadataReturn?.session !== closedSession) return;
  metadataReturn.closed = true;
  restoreMetadataFocus();
}

function openMetadata(column: TableColumnVO) {
  metadataReturn = {
    datasourceId: props.datasourceId,
    tableId: props.table.id,
    session: ++session,
    columnId: column.id,
    opener: document.activeElement,
    closed: false,
    refreshed: false,
  };
  metadataDialog.value?.open(column, session);
}

function openValues(column: TableColumnVO) {
  valuesDialog.value?.open(column);
}
</script>

<template>
  <section ref="columnPanel" class="column-panel" :aria-label="qualifiedName" tabindex="-1">
    <header class="workbench-row panel-head">
      <h2 class="panel-title">
        <span class="panel-title-name" :title="qualifiedName">{{ qualifiedName }}</span>
        <span v-if="table.description" class="panel-title-note" :title="table.description">
          {{ table.description }}
        </span>
      </h2>
      <div class="panel-actions">
        <el-button round @click="emit('sync')">{{ t("tableInfo.syncColumns") }}</el-button>
        <el-button round @click="emit('edit')">{{ t("common.edit") }}</el-button>
        <el-button round class="panel-remove" :disabled="removing" @click="emit('remove')">
          {{ t("common.remove") }}
        </el-button>
      </div>
    </header>

    <dl class="workbench-row panel-facts">
      <div>
        <dt>{{ t("tableInfo.columnTotal") }}</dt>
        <dd class="tabular-nums">
          {{ !columnsDenied && columnsQuery.data.value ? columns.length : "—" }}
        </dd>
      </div>
      <div>
        <dt>{{ t("column.sections.primaryKey") }}</dt>
        <dd :class="{ 'font-mono': primaryKeys.length }" :title="primaryKeys.join(', ')">
          {{ primaryKeys.length ? primaryKeys.join(", ") : "—" }}
        </dd>
      </div>
      <div v-if="updatedAt">
        <dt>{{ t("common.updatedAt") }}</dt>
        <dd class="tabular-nums">{{ formatDateTime(updatedAt) }}</dd>
      </div>
    </dl>

    <div class="workbench-row panel-toolbar">
      <el-input
        ref="columnSearch"
        v-model="keyword"
        class="panel-search"
        :placeholder="t('column.searchPlaceholder')"
        :aria-label="t('column.searchPlaceholder')"
        clearable
      >
        <template #prefix><Search :size="15" :stroke-width="1.75" aria-hidden="true" /></template>
      </el-input>
      <SegmentedTabs v-model="section" :tabs="sections" />
    </div>
    <p v-if="section === 'values'" class="workbench-row panel-hint">
      {{ t("column.valueMatchingHint") }}
    </p>

    <div v-if="descriptionLinkUnavailable" class="workbench-row mb-3">
      <Alert>
        <Info aria-hidden="true" />
        <AlertTitle>{{ t("column.descriptionLinkUnavailable") }}</AlertTitle>
        <AlertDescription>{{ t("column.descriptionLinkUnavailableHint") }}</AlertDescription>
        <el-button
          class="col-start-2 mt-2 justify-self-start"
          size="small"
          plain
          @click="clearUnavailableDescription"
        >
          {{ t("column.clearDescriptionLink") }}
        </el-button>
      </Alert>
    </div>
    <div v-if="columnLinkUnavailable" class="workbench-row mb-3">
      <Alert>
        <Info aria-hidden="true" />
        <AlertTitle>{{ t("datasource.columnLink.unavailable", { name: linkField }) }}</AlertTitle>
        <AlertDescription>{{ t("datasource.columnLink.unavailableHint") }}</AlertDescription>
        <el-button
          class="col-start-2 mt-2 justify-self-start"
          size="small"
          plain
          @click="clearUnavailableColumnLink"
        >
          {{ t("datasource.columnLink.clear") }}
        </el-button>
      </Alert>
    </div>
    <div v-if="columnsRefreshFailed" class="workbench-row mb-3">
      <Alert role="group" :aria-label="t('column.refreshFailed')">
        <Info aria-hidden="true" />
        <AlertTitle>{{ t("column.refreshFailed") }}</AlertTitle>
        <AlertDescription>{{ t("column.staleAfterRefresh") }}</AlertDescription>
        <Button
          variant="outline"
          size="sm"
          class="col-start-2 mt-2 justify-self-start"
          :disabled="columnsQuery.isFetching.value"
          @click="retryColumns"
        >
          {{ t("column.retryLoadingFields") }}
        </Button>
      </Alert>
    </div>
    <!-- Keep the live region mounted outside the busy table, including during retries. -->
    <p class="sr-only" role="status" aria-atomic="true">{{ fieldListStatus }}</p>

    <el-empty
      v-if="columnsDenied || (columnsQuery.isError.value && !columnsQuery.data.value)"
      class="panel-state"
      :description="t(columnsDenied ? 'common.noPermission' : 'common.loadFailed')"
    >
      <el-button round @click="columnsQuery.refetch()">{{ t("common.refresh") }}</el-button>
    </el-empty>
    <DataTableShell
      v-else
      :loading="columnsQuery.isPending.value"
      :aria-busy="columnsQuery.isFetching.value"
      :total="filteredColumns.length"
      :page="page"
      :page-size="PAGE_SIZE"
      :page-sizes="[PAGE_SIZE]"
      :viewport-label="sections.find((item) => item.key === section)?.label"
      @page-change="page = $event"
    >
      <TableColumnGrid
        :datasource-id="datasourceId"
        :table-id="table.id"
        :table-name="qualifiedName"
        :section="section"
        :description-field="descriptionField"
        :linked-column="linkedColumn?.name ?? ''"
        :rows="pagedColumns"
        :empty-text="emptyText"
        @open-metadata="openMetadata"
        @open-values="openValues"
        @toggle-description="toggleDescription"
      />
    </DataTableShell>

    <ColumnDescriptionCell
      v-if="descriptionOutsideGrid"
      :column-name="descriptionOutsideGrid.name"
      :table-name="qualifiedName"
      :description="descriptionOutsideGrid.description"
      open
      standalone
      @update:open="toggleDescription(descriptionOutsideGrid, $event)"
    />
    <ColumnMetadataDialog
      ref="metadata"
      :datasource-id="datasourceId"
      :datasource-name="datasourceName"
      :table-id="table.id"
      :table-name="qualifiedName"
      @saved="refreshColumns"
      @closed="metadataClosed"
    />
    <ColumnValuesDialog ref="values" :datasource-id="datasourceId" :table-id="table.id" />
  </section>
</template>

<style scoped>
.column-panel {
  display: flex;
  min-width: 0;
  min-height: 0;
  flex-direction: column;
}

.workbench-row {
  padding-inline: var(--workbench-inset);
}

.panel-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding-block: 18px 6px;
}

.panel-title {
  display: flex;
  min-width: 0;
  overflow: hidden;
  align-items: baseline;
  gap: 12px;
  margin: 0;
  color: var(--ink-heading);
  font-size: var(--font-size-section);
  font-weight: 600;
  letter-spacing: -0.01em;
  line-height: 1.35;
}

/* Keep the table name whole; the description truncates first. */
.panel-title-name {
  flex-shrink: 0;
  max-width: 100%;
  overflow: hidden;
  font-family: var(--font-mono);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.panel-title-note {
  flex-shrink: 1;
  min-width: 0;
  overflow: hidden;
  color: var(--ep-text-color-secondary);
  font-size: var(--font-size-body);
  font-weight: 400;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.panel-actions {
  display: flex;
  flex-shrink: 0;
  gap: 8px;
}

.panel-actions .ep-button + .ep-button {
  margin-left: 0;
}

.panel-remove:hover,
.panel-remove:focus-visible {
  border-color: var(--ep-color-danger-light-5);
  background: var(--ep-color-danger-light-9);
  color: var(--ep-color-danger);
}

.panel-facts {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 28px;
  margin: 0;
  font-size: var(--font-size-body);
  line-height: 22px;
}

.panel-facts > div {
  display: flex;
  min-width: 0;
  align-items: baseline;
  gap: 8px;
}

.panel-facts dt {
  color: var(--ink-secondary);
}

.panel-facts dd {
  min-width: 0;
  max-width: 36ch;
  margin: 0;
  overflow: hidden;
  color: var(--ink-primary);
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.panel-toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding-block: 16px 12px;
  border-block-end: 1px solid var(--stroke-default);
}

.panel-search {
  width: 260px;
  max-width: 100%;
  --ep-input-border-radius: var(--radius-control);
  --ep-input-height: 32px;
}

.panel-search :deep(.ep-input__wrapper) {
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-default);
  box-shadow: none;
  transition: border-color var(--xiaoai-motion);
}

.panel-search :deep(.ep-input__wrapper.is-focus) {
  border-color: var(--brand-primary);
  box-shadow: none;
}

/* 分段控件与搜索框同高 32px，靠右放在同一行 */
.panel-toolbar .segmented-tabs {
  width: auto;
}

.panel-toolbar :deep(.segmented-tab) {
  min-height: 28px;
}

.panel-hint {
  margin: -4px 0 12px;
  color: var(--ep-text-color-secondary);
  font-size: var(--font-size-support);
  line-height: 18px;
}

.panel-state {
  flex: 1;
}

.column-panel > .data-table-shell {
  border: 0;
  border-radius: 0;
  background: transparent;
  box-shadow: none;
}

/* Only the desktop workbench has a constrained height. On mobile, the
   responsive rows need to size the table so the footer follows their content. */
@media (width >= 768px) {
  .column-panel {
    --workbench-inset: 16px;
  }

  .panel-head {
    padding-block: 12px 4px;
  }

  .panel-toolbar {
    gap: 8px;
    padding-block: 8px;
  }

  .column-panel > .data-table-shell :deep(.console-list-table) {
    --table-row-min: 28px;
    --list-row-height: 28px;
    --list-cell-size: 24px;
    --ep-table-header-bg-color: var(--surface-subtle);
  }

  .column-panel :deep(.ep-table__header th.ep-table__cell) {
    height: 32px;
    padding-block: 0;
  }

  .column-panel :deep(.ep-table__body td.ep-table__cell) {
    padding-block: 0;
    font-size: var(--font-size-support);
  }

  .column-panel :deep(.ep-switch) {
    height: 24px;
  }

  .column-panel > .data-table-shell {
    flex: 1 1 0;
    min-block-size: 0;
  }

  .column-panel > .data-table-shell :deep(.data-table-body) {
    display: block;
    flex: 1 1 0;
    min-block-size: 0;
    overflow: auto;
    overscroll-behavior-block: contain;
  }
}

.column-panel > .data-table-shell :deep(.ep-table__header th:first-child .cell),
.column-panel > .data-table-shell :deep(.ep-table__body td:first-child .cell) {
  padding-left: var(--workbench-inset);
}

.column-panel > .data-table-shell :deep(.ep-table__header th:last-child .cell),
.column-panel > .data-table-shell :deep(.ep-table__body td:last-child .cell) {
  padding-right: var(--workbench-inset);
}

.column-panel > .data-table-shell :deep(.identity-label) {
  color: var(--ep-text-color-primary);
  font-family: var(--font-mono);
  font-weight: 400;
}

.column-panel > .data-table-shell :deep(.identity-label:hover),
.column-panel > .data-table-shell :deep(.identity-label:focus-visible) {
  color: var(--brand-link);
}

.column-panel > .data-table-shell :deep(tr.column-link-target > td.ep-table__cell) {
  background: var(--brand-soft);
}

.column-panel > .data-table-shell :deep(tr.column-link-target .identity-label) {
  color: var(--brand-link);
  font-weight: 600;
}

.column-panel > .data-table-shell :deep(.column-type) {
  color: var(--ep-text-color-secondary);
}

.column-panel > .data-table-shell :deep(.data-table-footer) {
  min-height: 44px;
  padding: 4px var(--workbench-inset);
  border-top: 1px solid var(--stroke-default);
}

.column-panel > .data-table-shell :deep(.total-text) {
  font-size: var(--font-size-support);
}

/* Keep the data viewport readable on short desktops. The toolbar stays on one
   row: the search narrows and the tabs scroll inside their own strip. */
@media (width >= 768px) and (height < 650px) {
  .panel-head {
    padding-block: 12px 4px;
  }

  .panel-toolbar {
    flex-wrap: nowrap;
    gap: 8px;
    padding-block: 8px;
  }

  .panel-search {
    width: auto;
    min-width: min(100%, 128px);
    max-width: 260px;
    flex: 1 1 128px;
  }
}

@media (width < 768px) {
  .column-panel > .data-table-shell :deep(.console-list-table) {
    --list-cell-size: calc(var(--workbench-row-height) - 12px);
  }

  .panel-head {
    flex-wrap: wrap;
  }

  .panel-title {
    display: grid;
    width: 100%;
    gap: 4px;
  }

  .panel-title-name {
    overflow-wrap: anywhere;
    white-space: normal;
  }

  .panel-actions {
    flex-wrap: wrap;
  }

  .panel-search {
    width: 100%;
  }
}
</style>
