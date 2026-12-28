<route lang="yaml">
meta:
  admin: true
</route>

<script setup lang="ts">
import { computed, ref } from "vue";
import { useLocalStorage } from "@vueuse/core";
import { ElMessage } from "element-plus";
import { confirm } from "~/composables/confirm";
import { useI18n } from "vue-i18n";
import { useRoute } from "vue-router";
import { useQuery, useQueryClient } from "@tanstack/vue-query";
import type { DatasourceVO } from "~/api/datasource";
import { deleteDataSource, getDataSource, listDataSources } from "~/api/datasource";
import { datasourceKeys, workbenchKeys } from "~/api/query-keys";
import { CircleAlert, FileUp, LoaderCircle, Plus, RefreshCw } from "@lucide/vue";
import CollectionFeedback from "~/components/common/CollectionFeedback.vue";
import { Button } from "~/components/ui/button";
import ListToolbar from "~/components/common/ListToolbar.vue";
import ViewModeToggle from "~/components/common/ViewModeToggle.vue";
import DatasourceCardGrid from "~/components/datasource/DatasourceCardGrid.vue";
import { notifyError } from "~/api/http";
import { useSemanticPackageExport } from "~/composables/useSemanticPackageExport";
import { simpleCatalogQuery } from "~/utils/catalog-query";
import { useSectionCatalog } from "~/composables/useSectionCatalog";

const { t } = useI18n();
const route = useRoute();
const queryClient = useQueryClient();

const dialogVisible = ref(false);
const viewMode = useLocalStorage<"table" | "cards">("xiaoai.datasources.view", "table");
const currentDatasource = ref<DatasourceVO | null>(null);
const {
  filters,
  keyword: searchKeyword,
  submitSearch,
  clearSearch,
  serverPagination,
} = useSectionCatalog();

const { exporting, exportPackage } = useSemanticPackageExport();

const datasourceQueryKey = computed(() =>
  datasourceKeys.list(filters.value.page, filters.value.size, filters.value.q),
);

const { data, isFetching, isPending, isError, refetch } = useQuery({
  queryKey: datasourceQueryKey,
  queryFn: ({ queryKey: [, , { page, size, keyword }], signal }) =>
    listDataSources(page, size, keyword || undefined, signal),
});
const datasourceList = computed(() => data.value?.data ?? []);
const { total, correctingPage, changePage, changeSize } = serverPagination(
  data,
  isFetching,
  isError,
);
const stale = computed(() => isError.value && datasourceList.value.length > 0);

const invalidateDatasourceLists = () =>
  queryClient.invalidateQueries({ queryKey: datasourceKeys.lists() });
const invalidateWorkbench = () => queryClient.invalidateQueries({ queryKey: workbenchKeys.all });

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
  query: simpleCatalogQuery(filters.value),
});

function prefetchFromLink(event: Event) {
  const target = event.target as HTMLElement | null;
  const link = target?.closest?.("a[href]") as HTMLAnchorElement | null;
  const match = link?.pathname.match(/^\/datasources\/([^/]+)\/tables/);
  if (!match) return;
  const id = decodeURIComponent(match[1]);
  void queryClient.prefetchQuery({
    queryKey: datasourceKeys.detail(id),
    queryFn: ({ signal }) => getDataSource(id, signal),
    meta: { inlineError: true },
  });
}

const handleDelete = async (datasource: DatasourceVO) => {
  const confirmed = await confirm({
    title: t("common.warning"),
    description: t("datasource.deleteConfirmMessage", { name: datasource.name }),
    tone: "danger",
  });
  if (!confirmed) return;

  try {
    await deleteDataSource(datasource.id);
    ElMessage.success(t("common.deleteSuccess"));
    void invalidateWorkbench();
    await invalidateDatasourceLists();
  } catch (error) {
    console.error("Failed to delete:", error);
    notifyError(error, t("common.operationFailed"));
  }
};
</script>

<template>
  <ListPageShell fill-available>
    <template #heading>
      <DetailPageShell
        :breadcrumbs="[{ label: t('layout.side.groups.data') }, { label: t('datasource.title') }]"
        :title="t('datasource.title')"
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
      :total="total"
      :page="filters.page"
      :page-size="filters.size"
      :pagination-disabled="isFetching"
      :frameless="viewMode === 'cards'"
      :skeleton="isPending || correctingPage"
      :skeleton-label="t('datasource.catalog.loading')"
      :skeleton-variant="viewMode === 'cards' ? 'cards' : 'table'"
      @page-change="changePage"
      @page-size-change="changeSize"
      @mouseover="prefetchFromLink"
      @focusin="prefetchFromLink"
    >
      <template #toolbar>
        <ListToolbar
          v-model="searchKeyword"
          catalog
          :placeholder="t('datasource.searchPlaceholder')"
          @search="submitSearch(refetch)"
          @clear="clearSearch()"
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
              <RefreshCw v-else :size="16" :stroke-width="1.75" aria-hidden="true" />
            </Button>
          </template>
        </ListToolbar>
      </template>

      <CollectionFeedback
        v-if="isError && !stale"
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
        <Button v-if="filters.q" type="button" variant="outline" @click="clearSearch()">{{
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
          @export="exportPackage"
        />
      </template>
    </DataTableShell>

    <DatasourceDialog v-model="dialogVisible" :datasource="currentDatasource" />
  </ListPageShell>
</template>

<style scoped>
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
