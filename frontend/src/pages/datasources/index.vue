<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { useLocalStorage } from "@vueuse/core";
import { ElMessage, ElMessageBox } from "element-plus";
import { useI18n } from "vue-i18n";
import { useRoute, useRouter } from "vue-router";
import { keepPreviousData, useQuery, useQueryClient } from "@tanstack/vue-query";
import type { DatasourceVO } from "~/api/datasource";
import { deleteDataSource, listDataSources } from "~/api/datasource";
import { datasourceKeys, workbenchKeys } from "~/api/query-keys";
import { CircleAlert, FileUp, LoaderCircle, Plus, RefreshCw as Refresh } from "@lucide/vue";
import CollectionFeedback from "~/components/common/CollectionFeedback.vue";
import { Button } from "~/components/ui/button";
import { Skeleton } from "~/components/ui/skeleton";
import AuthDialog from "~/components/common/AuthDialog.vue";
import ListToolbar from "~/components/common/ListToolbar.vue";
import ViewModeToggle from "~/components/common/ViewModeToggle.vue";
import DatasourceCardGrid from "~/components/datasource/DatasourceCardGrid.vue";
import { notifyError } from "~/api/http";
import { useSemanticPackageExport } from "~/composables/useSemanticPackageExport";
import {
  maxSourcePage,
  readSourceCatalogQuery,
  sourceCatalogQuery,
  type SourceCatalogQuery,
} from "~/components/datasource/sourceCatalog";

const { t } = useI18n();
const route = useRoute();
const router = useRouter();
const queryClient = useQueryClient();

const dialogVisible = ref(false);
const viewMode = useLocalStorage<"table" | "cards">("xiaoai.datasources.view", "table");
const currentDatasource = ref<DatasourceVO | null>(null);
const filters = computed(() => readSourceCatalogQuery(route.query));
const searchKeyword = ref(filters.value.q);

watch(
  () => filters.value.q,
  (value) => {
    searchKeyword.value = value;
  },
);

function openQuery(next: SourceCatalogQuery, replace = false) {
  const location = { query: { ...route.query, ...sourceCatalogQuery(next) } };
  return replace ? router.replace(location) : router.push(location);
}

const authDialogVisible = ref(false);
const authResourceId = ref("");
const { exporting, exportPackage } = useSemanticPackageExport();

const datasourceQueryKey = computed(() =>
  datasourceKeys.list(filters.value.page, filters.value.size, filters.value.q),
);

const { data, isFetching, isPending, isError, isPlaceholderData, refetch } = useQuery({
  queryKey: datasourceQueryKey,
  queryFn: ({ queryKey: [, , { page, size, keyword }], signal }) =>
    listDataSources(page, size, keyword || undefined, signal),
  placeholderData: keepPreviousData,
});
const pending = computed(() => isPending.value || isPlaceholderData.value);
const datasourcePage = computed(() => (pending.value ? undefined : data.value));
const datasourceList = computed(() => datasourcePage.value?.data ?? []);
const total = computed(() => datasourcePage.value?.total ?? 0);
const stale = computed(() => isError.value && datasourceList.value.length > 0);
const invalidPage = computed(() =>
  Boolean(
    datasourcePage.value && filters.value.page > maxSourcePage(total.value, filters.value.size),
  ),
);
watch(
  [invalidPage, total],
  ([invalid]) => {
    if (invalid && !isError.value) {
      void openQuery(
        { ...filters.value, page: maxSourcePage(total.value, filters.value.size) },
        true,
      );
    }
  },
  { immediate: true },
);

const invalidateDatasourceLists = () =>
  queryClient.invalidateQueries({ queryKey: datasourceKeys.lists() });
const invalidateWorkbench = () => queryClient.invalidateQueries({ queryKey: workbenchKeys.all });

const handleAuthorize = (datasource: DatasourceVO) => {
  authResourceId.value = datasource.id;
  authDialogVisible.value = true;
};

const handleSearch = () => {
  const q = searchKeyword.value.trim();
  searchKeyword.value = q;
  if (q === filters.value.q && filters.value.page === 1) void refetch();
  else void openQuery({ ...filters.value, q, page: 1 });
};

const handleClearSearch = () => {
  searchKeyword.value = "";
  if (filters.value.q || filters.value.page !== 1) {
    void openQuery({ ...filters.value, q: "", page: 1 });
  }
};

const handlePageChange = (page: number) => {
  if (page !== filters.value.page && !pending.value && !invalidPage.value) {
    void openQuery({ ...filters.value, page });
  }
};

const handlePageSizeChange = (size: number) => {
  if (size !== filters.value.size && !pending.value) {
    void openQuery({ ...filters.value, size, page: 1 });
  }
};

const handleCreate = () => {
  currentDatasource.value = null;
  dialogVisible.value = true;
};

const handleEdit = (datasource: DatasourceVO) => {
  currentDatasource.value = { ...datasource };
  dialogVisible.value = true;
};

const datasourcePath = (datasource: DatasourceVO) => ({
  path: `/datasources/${encodeURIComponent(datasource.id)}/tables`,
  query: sourceCatalogQuery(filters.value),
});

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
</script>

<template>
  <ListPageShell fill-available>
    <template #heading>
      <DetailPageShell
        :breadcrumbs="[{ label: t('layout.side.groups.data') }, { label: t('datasource.title') }]"
        :title="t('datasource.title')"
        :description="t('datasource.subtitle')"
      >
        <template #actions>
          <Button variant="outline" as-child>
            <RouterLink to="/datasources/import">
              <FileUp :size="16" :stroke-width="1.75" aria-hidden="true" />
              {{ t("semanticPackage.import.action") }}
            </RouterLink>
          </Button>
          <Button type="button" @click="handleCreate">
            <Plus :size="16" :stroke-width="1.75" aria-hidden="true" />
            {{ t("datasource.createButton") }}
          </Button>
        </template>
      </DetailPageShell>
    </template>

    <DataTableShell
      catalog
      :viewport-label="t('datasource.title')"
      :viewport-key="route.fullPath"
      :total="invalidPage ? 0 : total"
      :page="filters.page"
      :page-size="filters.size"
      :pagination-disabled="isFetching"
      :frameless="viewMode === 'cards'"
      @page-change="handlePageChange"
      @page-size-change="handlePageSizeChange"
    >
      <template #toolbar>
        <ListToolbar
          v-model="searchKeyword"
          catalog
          :placeholder="t('datasource.searchPlaceholder')"
          @search="handleSearch"
          @clear="handleClearSearch"
        >
          <template #actions>
            <ViewModeToggle v-model="viewMode" />
            <Button
              type="button"
              variant="outline"
              size="icon"
              class="catalog-refresh"
              :disabled="isFetching"
              :aria-label="t('common.refresh')"
              :title="t('common.refresh')"
              @click="refetch()"
            >
              <LoaderCircle v-if="isFetching" :size="16" class="animate-spin" aria-hidden="true" />
              <Refresh v-else :size="16" :stroke-width="1.75" aria-hidden="true" />
            </Button>
          </template>
        </ListToolbar>
      </template>

      <div
        v-if="pending || invalidPage"
        class="catalog-skeleton"
        aria-busy="true"
        role="status"
        :aria-label="t('datasource.catalog.loading')"
      >
        <div v-for="index in 4" :key="index" class="catalog-skeleton-row">
          <Skeleton class="h-4 w-full" />
          <Skeleton class="h-4 w-full" />
          <Skeleton class="h-4 w-full" />
        </div>
      </div>
      <CollectionFeedback
        v-else-if="isError && !stale"
        kind="error"
        :title="t('datasource.catalog.loadFailed')"
        :description="t('datasource.catalog.loadFailedHint')"
      >
        <Button type="button" variant="outline" @click="refetch()">{{
          t("datasource.catalog.retry")
        }}</Button>
      </CollectionFeedback>
      <CollectionFeedback
        v-else-if="!datasourceList.length"
        :kind="filters.q ? 'filtered' : 'empty'"
        :title="t(filters.q ? 'common.noSearchResults' : 'datasource.emptyList')"
        :description="
          filters.q
            ? t('datasource.catalog.searchHint', { query: filters.q })
            : t('datasource.catalog.emptyHint')
        "
      >
        <Button v-if="filters.q" type="button" variant="outline" @click="handleClearSearch">{{
          t("common.clearSearch")
        }}</Button>
        <Button v-else type="button" variant="outline" @click="handleCreate">{{
          t("datasource.createButton")
        }}</Button>
      </CollectionFeedback>
      <template v-else>
        <div v-if="stale" class="catalog-stale" role="status">
          <span
            ><CircleAlert :size="16" :stroke-width="1.75" aria-hidden="true" />{{
              t("datasource.catalog.stale")
            }}</span
          >
          <Button
            type="button"
            variant="outline"
            size="sm"
            :disabled="isFetching"
            @click="refetch()"
            >{{ t("datasource.catalog.retry") }}</Button
          >
        </div>
        <DatasourceCardGrid
          v-if="viewMode === 'cards'"
          :datasources="datasourceList"
          :to="datasourcePath"
        />
        <DatasourceTable
          v-else
          :data="datasourceList"
          :to="datasourcePath"
          :exporting="exporting"
          @edit="handleEdit"
          @delete="handleDelete"
          @authorize="handleAuthorize"
          @export="exportPackage"
        />
      </template>
    </DataTableShell>

    <DatasourceDialog v-model="dialogVisible" :datasource="currentDatasource" />

    <AuthDialog
      v-model:visible="authDialogVisible"
      resource-type="DATA_SOURCE"
      :resource-id="authResourceId"
    />
  </ListPageShell>
</template>

<style scoped>
.catalog-skeleton {
  display: grid;
}
.catalog-skeleton-row {
  display: grid;
  min-height: 46px;
  grid-template-columns: minmax(80px, 2fr) repeat(2, minmax(30px, 1fr));
  align-items: center;
  gap: 16px;
  padding: 8px 16px;
}
.catalog-skeleton-row + .catalog-skeleton-row {
  border-block-start: 1px solid var(--stroke-default);
}
.catalog-stale {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 16px;
  padding: 8px 12px;
  border-block-end: 1px solid var(--stroke-default);
  background: var(--surface-subtle);
  color: var(--ink-primary);
  font-size: var(--font-size-support);
}
.catalog-stale > span {
  display: flex;
  align-items: center;
  gap: 8px;
}
.catalog-stale :deep(svg) {
  flex-shrink: 0;
  color: var(--status-warning);
}
@media (width < 768px) {
  .catalog-refresh {
    min-height: 40px;
    min-width: 40px;
  }
}
</style>
