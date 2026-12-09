<route lang="yaml">
meta:
  activeMenu: /datasources
</route>

<script setup lang="ts">
import { Plus } from "@lucide/vue";
import { useQueryClient } from "@tanstack/vue-query";
import { useEventBus } from "@vueuse/core";
import { ElMessage, ElMessageBox } from "element-plus";
import { computed, nextTick, onScopeDispose, ref, useTemplateRef, watch } from "vue";
import { useI18n } from "vue-i18n";
import { useRoute, useRouter } from "vue-router";
import { notifyError } from "~/api/http";
import { datasourceKeys } from "~/api/query-keys";
import { deleteTable, type TableInfoVO } from "~/api/tableinfo";
import CollectionFeedback from "~/components/common/CollectionFeedback.vue";
import DatasourceWorkspaceControls from "~/components/datasource/DatasourceWorkspaceControls.vue";
import { Button } from "~/components/ui/button";
import { assistantWorkspaceChange } from "~/composables/useAssistantDock";
import { useDatasourceDetail, useDatasourceTables } from "~/composables/useDatasourceTables";
import { useQueryField, workspaceListLocation } from "~/composables/useWorkspaceRoute";
import { useRecordVisit } from "~/composables/useRecentVisits";

const { t } = useI18n();
const queryClient = useQueryClient();
const route = useRoute("/datasources/[id]/tables/");
const router = useRouter();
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
const noImportedTables = computed(() => tablesQuery.data.value?.length === 0);

const syncDialog = useTemplateRef<{ open: (table: TableInfoVO) => void }>("syncDialog");
const metadataDialog = useTemplateRef<{ open: (table: TableInfoVO) => void }>("metadataDialog");
const addDialog = useTemplateRef<{ open: () => void }>("addDialog");
const tablePanel = useTemplateRef<{ focus: () => void }>("tablePanel");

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
watch(
  () => activeTable.value?.id,
  (id) => {
    if (id && id !== tableQuery.value) tableQuery.value = id;
  },
  { immediate: true },
);

function selectTable(tableId: string) {
  tableQuery.value = tableId;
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
    try {
      await ElMessageBox.confirm(t("tableInfo.removeConfirm", { name }), t("common.warning"), {
        confirmButtonText: t("common.confirm"),
        cancelButtonText: t("common.cancel"),
        type: "warning",
      });
    } catch {
      return;
    }
    if (!currentView()) return;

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
  <ListPageShell class="workbench-page">
    <template #heading>
      <DetailPageShell :breadcrumbs="breadcrumbs" :title="datasource?.name || datasourceId">
        <template #meta>
          <span v-if="datasource?.type">{{ t("common.type") }}: {{ datasource.type }}</span>
          <span v-if="datasource?.default_schema">
            {{ t("common.schema") }}: {{ datasource.default_schema }}
          </span>
          <span v-if="tablesQuery.data.value">
            {{ t("tableInfo.importedTables") }}: {{ tables.length }}
          </span>
          <span class="inline-flex min-w-0 items-center gap-1">
            ID: <span class="truncate font-mono" :title="datasourceId">{{ datasourceId }}</span>
            <CopyButton
              :text="datasourceId"
              :label="t('common.copyNamed', { name: `${t('common.dataSource')} ID` })"
            />
          </span>
        </template>
        <template #actions>
          <DatasourceWorkspaceControls
            :refreshing="tablesQuery.isFetching.value"
            @refresh="refresh"
            @history="syncLogVisible = true"
          />
          <el-button v-if="!noImportedTables" round type="primary" :icon="Plus" @click="openAdd">
            {{ t("tableInfo.addTable") }}
          </el-button>
        </template>
      </DetailPageShell>
    </template>

    <section
      v-loading="tablesQuery.isPending.value || detailQuery.isPending.value"
      class="workbench"
      :class="{ 'is-empty': noImportedTables }"
    >
      <el-empty
        v-if="tablesQuery.isError.value && !tablesQuery.data.value"
        class="workbench-state"
        :description="t('common.loadFailed')"
      >
        <el-button round @click="tablesQuery.refetch()">{{ t("common.refresh") }}</el-button>
      </el-empty>
      <CollectionFeedback
        v-else-if="noImportedTables"
        kind="empty"
        :title="t('tableInfo.emptyList')"
        :description="t('tableInfo.emptyListHint')"
      >
        <Button class="first-table-action" type="button" @click="openAdd">
          <Plus :size="15" :stroke-width="1.75" aria-hidden="true" />
          {{ t("tableInfo.addTable") }}
        </Button>
      </CollectionFeedback>
      <div v-else-if="tablesQuery.data.value" class="workbench-grid">
        <DatasourceTableTree
          :tables="orderedTables"
          :active="activeTable?.id"
          @select="selectTable"
        />
        <div class="workbench-divider" aria-hidden="true" />
        <TableColumnPanel
          v-if="activeTable"
          ref="tablePanel"
          :datasource-id="datasourceId"
          :datasource-name="datasource?.name || datasourceId"
          :table="activeTable"
          :removing="removing"
          @sync="openSync"
          @edit="openMetadata"
          @remove="removeTable"
        />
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
        <el-empty
          v-else
          class="workbench-state"
          :description="t('tableInfo.noTableSelected')"
          :image-size="96"
        />
      </div>
    </section>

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
  </ListPageShell>
</template>

<style scoped>
.workbench-page {
  height: 100%;
}

.workbench-page :deep(.detail-shell-title-row h1) {
  font-size: var(--font-size-page);
  letter-spacing: -0.02em;
}

.workbench-page :deep(.detail-shell-actions) {
  flex-shrink: 0;
}

.workbench {
  display: flex;
  flex: 1;
  min-height: 480px;
  flex-direction: column;
  overflow: hidden;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-panel);
  background: var(--ep-bg-color);
}

.workbench.is-empty {
  flex: none;
  min-height: 0;
}

@media (width < 768px) {
  .first-table-action {
    min-height: var(--list-row-height);
  }
}

.workbench-grid {
  display: grid;
  flex: 1;
  min-height: 0;
  grid-template-columns: var(--workbench-tree-width) 1px minmax(0, 1fr);
}

.workbench-divider {
  background: var(--stroke-default);
}

.workbench-state {
  flex: 1;
}

@media (width < 768px) {
  .workbench-page {
    height: auto;
  }

  .workbench-page :deep(.detail-shell-actions .ep-button--primary) {
    min-height: var(--list-row-height);
  }

  .workbench {
    min-height: 0;
  }

  .workbench-grid {
    grid-template-columns: minmax(0, 1fr);
  }

  .workbench-divider {
    height: 1px;
  }
}
</style>
