<script setup lang="ts">
import { computed, ref } from "vue";
import { useLocalStorage } from "@vueuse/core";
import { ElMessage, ElMessageBox } from "element-plus";
import { useI18n } from "vue-i18n";
import { useRouter } from "vue-router";
import { keepPreviousData, useQuery, useQueryClient } from "@tanstack/vue-query";
import type { DatasourceVO } from "~/api/datasource";
import { deleteDataSource, listDataSources } from "~/api/datasource";
import { datasourceKeys, workbenchKeys } from "~/api/query-keys";
import { Plus, RefreshCw as Refresh } from "@lucide/vue";
import AuthDialog from "~/components/common/AuthDialog.vue";
import ListToolbar from "~/components/common/ListToolbar.vue";
import ViewModeToggle from "~/components/common/ViewModeToggle.vue";
import DatasourceCardGrid from "~/components/datasource/DatasourceCardGrid.vue";
import { notifyError } from "~/api/http";
import { useListRoute } from "~/composables/useWorkspaceRoute";

const { t } = useI18n();
const router = useRouter();
const queryClient = useQueryClient();

const dialogVisible = ref(false);
const viewMode = useLocalStorage<"table" | "cards">("xiaoai.datasources.view", "table");
const currentDatasource = ref<DatasourceVO | null>(null);
const listRoute = useListRoute();
const searchKeyword = ref(listRoute.initial.keyword);
const appliedKeyword = ref(listRoute.initial.keyword);
const page = ref(listRoute.initial.page);
const pageSize = ref(listRoute.initial.size);

const authDialogVisible = ref(false);
const authResourceId = ref("");

const datasourceQueryKey = computed(() =>
  datasourceKeys.list(page.value, pageSize.value, appliedKeyword.value),
);

const {
  data: datasourcePage,
  isFetching,
  refetch,
} = useQuery({
  queryKey: datasourceQueryKey,
  queryFn: ({ signal }) =>
    listDataSources(page.value, pageSize.value, appliedKeyword.value || undefined, signal),
  placeholderData: keepPreviousData,
});

const loading = computed(() => isFetching.value);
const datasourceList = computed(() => datasourcePage.value?.data || []);
const total = computed(() => datasourcePage.value?.total ?? 0);

const invalidateDatasourceLists = () =>
  queryClient.invalidateQueries({ queryKey: datasourceKeys.lists() });
const invalidateWorkbench = () => queryClient.invalidateQueries({ queryKey: workbenchKeys.all });

const handleAuthorize = (datasource: DatasourceVO) => {
  authResourceId.value = datasource.id;
  authDialogVisible.value = true;
};

const handleSearch = () => {
  const isSameQuery = appliedKeyword.value === searchKeyword.value && page.value === 1;
  appliedKeyword.value = searchKeyword.value;
  page.value = 1;
  listRoute.sync(appliedKeyword.value, page.value, pageSize.value);
  if (isSameQuery) {
    void refetch();
  }
};

const handleClearSearch = () => {
  searchKeyword.value = "";
  appliedKeyword.value = "";
  page.value = 1;
  listRoute.sync("", 1, pageSize.value);
};

const handlePageChange = (p: number) => {
  page.value = p;
  listRoute.sync(appliedKeyword.value, p, pageSize.value);
};

const handlePageSizeChange = (ps: number) => {
  pageSize.value = ps;
  page.value = 1;
  listRoute.sync(appliedKeyword.value, 1, pageSize.value);
};

const handleRefresh = () => {
  invalidateDatasourceLists();
};

const handleCreate = () => {
  currentDatasource.value = null;
  dialogVisible.value = true;
};

const handleEdit = (datasource: DatasourceVO) => {
  currentDatasource.value = { ...datasource };
  dialogVisible.value = true;
};

const datasourcePath = (datasource: DatasourceVO) =>
  listRoute.toDetail(
    `/datasources/${datasource.id}/tables`,
    appliedKeyword.value,
    page.value,
    pageSize.value,
  );

const handleTableManage = (datasource: DatasourceVO) => router.push(datasourcePath(datasource));

const handleDelete = async (datasource: DatasourceVO) => {
  try {
    await ElMessageBox.confirm(
      t("datasource.deleteConfirmMessage", { name: datasource.name }),
      t("common.warning"),
      {
        confirmButtonText: t("common.confirm"),
        cancelButtonText: t("common.cancel"),
        type: "warning",
      },
    );

    await deleteDataSource(datasource.id);
    ElMessage.success(t("common.deleteSuccess"));
    void invalidateWorkbench();
    await invalidateDatasourceLists();
  } catch (error) {
    if (error !== "cancel" && error !== "close") {
      console.error("Failed to delete:", error);
      notifyError(error, t("common.operationFailed"));
    }
  }
};

const handleDialogSuccess = () => {
  dialogVisible.value = false;
  invalidateDatasourceLists();
  invalidateWorkbench();
};
</script>

<template>
  <ListPageShell :title="t('datasource.title')" :description="t('datasource.subtitle')">
    <template #actions>
      <ViewModeToggle v-model="viewMode" />
      <el-button :icon="Refresh" :loading="loading" @click="handleRefresh">
        {{ t("common.refresh") }}
      </el-button>
      <el-button type="primary" :icon="Plus" @click="handleCreate">
        {{ t("datasource.createButton") }}
      </el-button>
    </template>

    <DataTableShell
      :loading="loading"
      :total="total"
      :page="page"
      :page-size="pageSize"
      :frameless="viewMode === 'cards'"
      @page-change="handlePageChange"
      @page-size-change="handlePageSizeChange"
    >
      <template #toolbar>
        <ListToolbar
          v-model="searchKeyword"
          :placeholder="t('datasource.searchPlaceholder')"
          @search="handleSearch"
          @clear="handleClearSearch"
        />
      </template>
      <DatasourceCardGrid
        v-if="viewMode === 'cards'"
        :datasources="datasourceList"
        :has-filter="!!appliedKeyword"
        :to="datasourcePath"
      />
      <DatasourceTable
        v-else
        :data="datasourceList"
        :has-filter="!!appliedKeyword"
        @edit="handleEdit"
        @delete="handleDelete"
        @table-manage="handleTableManage"
        @authorize="handleAuthorize"
      />
    </DataTableShell>

    <DatasourceDialog
      v-model="dialogVisible"
      :datasource="currentDatasource"
      @success="handleDialogSuccess"
    />

    <AuthDialog
      v-model:visible="authDialogVisible"
      resource-type="DATA_SOURCE"
      :resource-id="authResourceId"
    />
  </ListPageShell>
</template>
