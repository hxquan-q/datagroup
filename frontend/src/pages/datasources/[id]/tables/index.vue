<route lang="yaml">
meta:
  activeMenu: /datasources
  admin: true
</route>

<script setup lang="ts">
import { Empty, EmptyHeader, EmptyDescription, EmptyContent } from "~/components/ui/empty";
import { Plus } from "@lucide/vue";
import { useQueryClient } from "@tanstack/vue-query";
import { useEventBus } from "@vueuse/core";
import { confirm } from "~/composables/confirm";
import type { InfoListItem } from "~/components/common/InfoList.vue";
import { ElMessage } from "element-plus";
import { computed, nextTick, onScopeDispose, ref, useTemplateRef, watch } from "vue";
import { useI18n } from "vue-i18n";
import { useRoute, useRouter } from "vue-router";
import { notifyError } from "~/api/http";
import { datasourceKeys } from "~/api/query-keys";
import { deleteTable, type TableInfoVO } from "~/api/tableinfo";
import CollectionFeedback from "~/components/common/CollectionFeedback.vue";
import DatasourceTableTree from "~/components/datasource/DatasourceTableTree.vue";
import DatasourceWorkspaceControls from "~/components/datasource/DatasourceWorkspaceControls.vue";
import ObjectWorkbenchShell from "~/components/layouts/ObjectWorkbenchShell.vue";
import { Button } from "~/components/ui/button";
import { assistantWorkspaceChange } from "~/composables/useAssistantDock";
import { useDatasourceDetail, useDatasourceTables } from "~/composables/useDatasourceTables";
import { useSemanticPackageExport } from "~/composables/useSemanticPackageExport";
import { useAuthStore } from "~/stores/auth";
import { useQueryField, workspaceListLocation } from "~/composables/useWorkspaceRoute";
import { useRecordVisit } from "~/composables/useRecentVisits";

const { t } = useI18n();
const queryClient = useQueryClient();
const route = useRoute("/datasources/[id]/tables/");
const router = useRouter();
const auth = useAuthStore();
const removing = ref(false);
let mounted = true;
onScopeDispose(() => (mounted = false));
const datasourceId = computed(() => route.params.id);
const detailQuery = useDatasourceDetail(() => datasourceId.value);
const tablesQuery = useDatasourceTables(() => datasourceId.value);
const datasource = computed(() => detailQuery.data.value);
const sourceDetailsUnavailable = computed(() => detailQuery.isError.value && !datasource.value);
useRecordVisit("datasource", datasourceId, () => datasource.value?.name);
const tables = computed(() => tablesQuery.data.value ?? []);
const sourceFacts = computed<InfoListItem[]>(() => {
  const items: InfoListItem[] = [];
  const source = datasource.value;
  if (source?.type) items.push({ key: "type", label: t("common.type"), value: source.type });
  if (source?.default_schema) {
    items.push({ key: "schema", label: t("common.schema"), value: source.default_schema });
  }
  if (tablesQuery.data.value) {
    items.push({ key: "tables", label: t("tableInfo.importedTables"), value: tables.value.length });
  }
  items.push({ key: "id", label: "ID", value: datasourceId.value });
  return items;
});
const noImportedTables = computed(() => tablesQuery.data.value?.length === 0);
const editable = computed(() => auth.isAdmin);
const { exporting, exportPackage } = useSemanticPackageExport();
const importTo = computed(() => ({
  path: "/datasources/import",
  query: { target: datasourceId.value },
}));

function exportSource() {
  void exportPackage({
    id: datasourceId.value,
    name: datasource.value?.name || datasourceId.value,
  });
}

const syncDialog = useTemplateRef<{ open: (table: TableInfoVO) => void }>("syncDialog");
const metadataDialog = useTemplateRef<{ open: (table: TableInfoVO) => void }>("metadataDialog");
const addDialog = useTemplateRef<{ open: () => void }>("addDialog");
const tablePanel = useTemplateRef<{ focus: () => void }>("tablePanel");
const tableTree = useTemplateRef<InstanceType<typeof DatasourceTableTree>>("tableTree");
const outsideFilter = computed(() => tableTree.value?.outsideFilter);
const filterDescription = computed(() => {
  const match = outsideFilter.value?.match;
  if (match) return match.schema ? `${match.schema}.${match.name}` : match.name;
  return outsideFilter.value?.count ? t("tableInfo.selectTable") : t("tableInfo.noMatch");
});

async function retrySourceDetails(event: MouseEvent) {
  const source = datasourceId.value;
  const keyboard = event.detail === 0;
  const { isSuccess } = await detailQuery.refetch();
  if (!keyboard || !isSuccess) return;
  await nextTick();
  if (mounted && datasourceId.value === source && document.activeElement === document.body) {
    tablePanel.value?.focus();
  }
}
// 同步记录抽屉的开关记在地址栏里，工作台的“查看同步”带 ?syncLog=1 进来时直接打开
const syncLogQuery = useQueryField("syncLog");
const syncLogVisible = computed({
  get: () => syncLogQuery.value === "1",
  set: (visible: boolean) => (syncLogQuery.value = visible ? "1" : ""),
});

const breadcrumbs = computed(() => [
  { label: t("layout.side.dataSources"), to: workspaceListLocation("/datasources", route.query) },
  { label: datasource.value?.name || datasourceId.value },
]);

// 左树按这个顺序分组显示：默认 Schema 排最前，其余按 Schema 名，组内按表名
const orderedTables = computed(() => {
  const defaultSchema = datasource.value?.default_schema;
  return [...tables.value].sort(
    (a, b) =>
      Number(b.schema === defaultSchema) - Number(a.schema === defaultSchema) ||
      (a.schema || "—").localeCompare(b.schema || "—") ||
      a.name.localeCompare(b.name),
  );
});

// 当前表记在地址栏里，刷新和分享链接后仍停在同一张表
const tableQuery = useQueryField("table");
const activeTable = computed<TableInfoVO | undefined>(() => {
  const list = orderedTables.value;
  const current = list.find((table) => table.id === tableQuery.value);
  if (current) return current;
  // Without source settings, the first table is not necessarily in the default schema.
  if (!datasource.value) return undefined;
  const schema = datasource.value.default_schema;
  return (schema && list.find((table) => table.schema === schema)) || list[0];
});
// A field link must land on its table's field list, not behind the tree's search result.
watch(
  [() => route.query.fieldDescription, () => route.query.column, () => activeTable.value?.id],
  ([description, column]) => {
    if ((description || column) && outsideFilter.value) void tableTree.value?.clearSearch(false);
  },
  { flush: "post" },
);
watch(
  () => activeTable.value?.id,
  (id) => {
    if (id && id !== tableQuery.value) selectTable(id);
  },
  { immediate: true },
);

/** A `?column=` link names a field of the linked table only, so choosing a table drops it. */
function selectTable(tableId: string) {
  void router.replace({
    query: { ...route.query, table: tableId || undefined, column: undefined },
  });
}

function refresh() {
  return queryClient.invalidateQueries({ queryKey: datasourceKeys.detail(datasourceId.value) });
}

function openSync() {
  if (activeTable.value) syncDialog.value?.open(activeTable.value);
}

function openMetadata() {
  if (activeTable.value) metadataDialog.value?.open(activeTable.value);
}

function openAdd() {
  addDialog.value?.open();
}

async function removeTable() {
  const table = activeTable.value;
  if (!table || removing.value) return;
  const source = datasourceId.value;
  const path = route.path;
  const currentView = () => mounted && router.currentRoute.value.path === path;
  const name = table.schema ? `${table.schema}.${table.name}` : table.name;

  removing.value = true;
  try {
    const confirmed = await confirm({
      title: t("common.warning"),
      description: t("tableInfo.removeConfirm", { name }),
      tone: "danger",
    });
    if (!confirmed || !currentView()) return;

    await deleteTable(source, table.id);
    ElMessage.success(t("tableInfo.removeSuccess"));
    if (currentView() && activeTable.value?.id === table.id) {
      const list = orderedTables.value;
      const index = list.findIndex((item) => item.id === table.id);
      selectTable((list[index + 1] ?? list[index - 1])?.id ?? "");
    }
    await queryClient.invalidateQueries({ queryKey: datasourceKeys.detail(source) });
  } catch (error) {
    notifyError(error, t("tableInfo.removeFailed"));
  } finally {
    removing.value = false;
  }
}

useEventBus(assistantWorkspaceChange).on(() => void refresh());
</script>

<template>
  <ObjectWorkbenchShell
    :filled="tables.length > 0"
    :busy="tablesQuery.isPending.value || detailQuery.isPending.value"
  >
    <template #heading>
      <DetailPageShell :breadcrumbs="breadcrumbs" :title="datasource?.name || datasourceId">
        <template #meta>
          <InfoList layout="inline" :items="sourceFacts">
            <template #id="{ item }">
              <span class="truncate font-mono" :title="datasourceId">{{ item.value }}</span>
              <CopyButton
                :text="datasourceId"
                :label="t('common.copyNamed', { name: `${t('common.dataSource')} ID` })"
              />
            </template>
          </InfoList>
        </template>
        <template #actions>
          <DatasourceWorkspaceControls
            :refreshing="tablesQuery.isFetching.value"
            :editable="editable"
            :exporting="exporting !== null"
            :import-to="importTo"
            @refresh="refresh"
            @history="syncLogVisible = true"
            @export="exportSource"
          />
          <Button
            v-if="!noImportedTables"
            class="first-table-action"
            type="button"
            @click="openAdd"
          >
            <Plus :size="16" :stroke-width="1.75" aria-hidden="true" />
            {{ t("tableInfo.addTable") }}
          </Button>
        </template>
      </DetailPageShell>
    </template>

    <template #state>
      <Empty v-if="tablesQuery.isError.value && !tablesQuery.data.value"
        ><EmptyHeader
          ><EmptyDescription>{{ t("common.loadFailed") }}</EmptyDescription></EmptyHeader
        ><EmptyContent>
          <Button type="button" variant="outline" @click="tablesQuery.refetch()">{{
            t("common.refresh")
          }}</Button>
        </EmptyContent></Empty
      >
      <CollectionFeedback
        v-else-if="noImportedTables"
        kind="empty"
        :title="t('tableInfo.emptyList')"
        :description="t('tableInfo.emptyListHint')"
      >
        <Button class="first-table-action" type="button" @click="openAdd">
          <Plus :size="16" :stroke-width="1.75" aria-hidden="true" />
          {{ t("tableInfo.addTable") }}
        </Button>
      </CollectionFeedback>
    </template>

    <template #picker>
      <DatasourceTableTree
        :key="datasourceId"
        ref="tableTree"
        :tables="orderedTables"
        :active="activeTable?.id"
        @select="selectTable"
      />
    </template>

    <TableColumnPanel
      v-if="activeTable"
      v-show="!outsideFilter"
      ref="tablePanel"
      :datasource-id="datasourceId"
      :datasource-name="datasource?.name || datasourceId"
      :table="activeTable"
      :removing="removing"
      @sync="openSync"
      @edit="openMetadata"
      @remove="removeTable"
    />
    <template v-if="!activeTable || outsideFilter" #fallback>
      <CollectionFeedback
        v-if="activeTable && outsideFilter"
        :kind="outsideFilter.match ? 'match' : 'filtered'"
        class="table-filter-feedback [overflow-wrap:anywhere]"
        :title="t(outsideFilter.match ? 'tableInfo.singleMatch' : 'tableInfo.outsideFilter')"
        :description="filterDescription"
      >
        <p v-if="outsideFilter.match?.description" class="text-sm text-text-secondary">
          {{ outsideFilter.match.description }}
        </p>
        <div class="flex flex-wrap justify-center gap-2">
          <Button
            v-if="outsideFilter.match"
            type="button"
            variant="outline"
            @click="tableTree?.openMatch()"
          >
            {{ t("tableInfo.openMatch") }}
          </Button>
          <Button
            type="button"
            :variant="outsideFilter.match ? 'link' : 'outline'"
            @click="tableTree?.clearSearch()"
          >
            {{ t("common.clearSearch") }}
          </Button>
        </div>
      </CollectionFeedback>
      <CollectionFeedback
        v-else-if="sourceDetailsUnavailable"
        kind="error"
        :title="t('tableInfo.sourceDetailsFailed')"
        :description="t('tableInfo.sourceDetailsFailedHint')"
      >
        <Button
          variant="outline"
          :disabled="detailQuery.isFetching.value"
          @click="retrySourceDetails"
        >
          {{ t("tableInfo.retrySourceDetails") }}
        </Button>
      </CollectionFeedback>
      <Empty v-else
        ><EmptyHeader
          ><EmptyDescription>{{ t("tableInfo.noTableSelected") }}</EmptyDescription></EmptyHeader
        ></Empty
      >
    </template>

    <template #overlays>
      <SyncColumnsDialog ref="syncDialog" :datasource-id="datasourceId" />
      <TableMetadataDialog ref="metadataDialog" :datasource-id="datasourceId" />
      <AddTablesDialog
        :key="datasourceId"
        ref="addDialog"
        :datasource-id="datasourceId"
        :default-schema="datasource?.default_schema"
        @added="refresh"
      />
      <MetadataSyncLogDrawer v-model="syncLogVisible" :datasource-id="datasourceId" />
    </template>
  </ObjectWorkbenchShell>
</template>

<style scoped>
@media (width >= 768px) {
  .table-filter-feedback {
    height: 100%;
  }
}

@media (width < 768px) {
  .first-table-action {
    min-block-size: var(--list-row-height);
  }
}
</style>
