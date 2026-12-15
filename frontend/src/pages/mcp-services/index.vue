<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { useLocalStorage } from "@vueuse/core";
import { useQuery, useQueryClient } from "@tanstack/vue-query";
import { ElMessage } from "element-plus";
import { useI18n } from "vue-i18n";
import { useRoute, useRouter } from "vue-router";
import { ChevronDown, CircleAlert, LoaderCircle, Plus, RefreshCw, Shield } from "@lucide/vue";
import type { McpServiceVO } from "~/api/mcp-service";
import { notifyError } from "~/api/http";
import { deleteMcpService, listMcpServices } from "~/api/mcp-service";
import { mcpDirectoryKeys, mcpUsageKeys, workbenchKeys } from "~/api/query-keys";
import AuthDialog from "~/components/common/AuthDialog.vue";
import CollectionFeedback from "~/components/common/CollectionFeedback.vue";
import DataTableShell from "~/components/common/DataTableShell.vue";
import ListToolbar from "~/components/common/ListToolbar.vue";
import ViewModeToggle from "~/components/common/ViewModeToggle.vue";
import McpServiceCardGrid from "~/components/mcp-service/McpServiceCardGrid.vue";
import McpServiceTable from "~/components/mcp-service/McpServiceTable.vue";
import {
  mcpDirectoryQuery,
  readMcpDirectoryQuery,
  type McpDirectoryQuery,
} from "~/utils/mcp-directory";
import { Button } from "~/components/ui/button";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuRadioGroup,
  DropdownMenuRadioItem,
  DropdownMenuTrigger,
} from "~/components/ui/dropdown-menu";
import { Skeleton } from "~/components/ui/skeleton";
import { confirm } from "~/composables/confirm";
import { maxCatalogPage } from "~/utils/catalog-query";

const { t } = useI18n();
const route = useRoute();
const router = useRouter();
const queryClient = useQueryClient();

const dialogVisible = ref(false);
const authDialogVisible = ref(false);
const authResourceId = ref("");
const viewMode = useLocalStorage<"table" | "cards">("xiaoai.mcpServices.view", "table");

const filters = computed(() => readMcpDirectoryQuery(route.query));
const searchKeyword = ref(filters.value.q);
watch(
  () => filters.value.q,
  (keyword) => (searchKeyword.value = keyword),
);
const filtered = computed(() =>
  Boolean(filters.value.q || filters.value.status || filters.value.manage),
);

const statusOptions = computed<{ label: string; value: McpDirectoryQuery["status"] }[]>(() => [
  { label: t("mcpService.status.all"), value: "" },
  { label: t("mcpService.status.draft"), value: "DRAFT" },
  { label: t("mcpService.status.published"), value: "PUBLISHED" },
  { label: t("mcpService.status.disabled"), value: "DISABLED" },
]);
const statusLabel = computed(
  () => statusOptions.value.find((option) => option.value === filters.value.status)?.label,
);

function openQuery(next: McpDirectoryQuery, replace = false) {
  const location = { path: "/mcp-services", query: { ...route.query, ...mcpDirectoryQuery(next) } };
  return replace ? router.replace(location) : router.push(location);
}

const { data, isFetching, isPending, isError, refetch } = useQuery({
  queryKey: computed(() => mcpDirectoryKeys.list(filters.value)),
  queryFn: ({ queryKey: [, { page, size, q, status, manage }], signal }) =>
    listMcpServices(page, size, q || undefined, status || undefined, signal, manage || undefined),
  staleTime: 0,
  meta: { inlineError: true },
});

const services = computed(() => data.value?.data ?? []);
const total = computed(() => data.value?.total ?? 0);
const stale = computed(() => isError.value && services.value.length > 0);
const lastPage = computed(() => maxCatalogPage(total.value, filters.value.size));
const invalidPage = computed(() => Boolean(data.value && filters.value.page > lastPage.value));
// Only a fresh response from the server's EDIT-scoped listing grants directory actions.
const manageable = computed(() => filters.value.manage && !isFetching.value && !isError.value);
watch(
  [invalidPage, lastPage, isFetching, isError],
  ([invalid, page, fetching, error]) => {
    if (invalid && !fetching && !error) {
      void openQuery({ ...filters.value, page }, true);
    }
  },
  { immediate: true },
);

function handleSearch() {
  const q = searchKeyword.value.trim();
  searchKeyword.value = q;
  if (q === filters.value.q && filters.value.page === 1) void refetch();
  else void openQuery({ ...filters.value, q, page: 1 });
}

function clearSearch() {
  searchKeyword.value = "";
  void openQuery({ ...filters.value, q: "", page: 1 });
}

function clearFilters() {
  searchKeyword.value = "";
  void openQuery({ ...filters.value, q: "", status: "", manage: false, page: 1 });
}

function changeStatus(value: unknown) {
  const status = statusOptions.value.find((option) => option.value === value);
  if (status && status.value !== filters.value.status) {
    void openQuery({ ...filters.value, status: status.value, page: 1 });
  }
}

function changePage(page: number) {
  if (!isFetching.value && !invalidPage.value && filters.value.page !== page) {
    void openQuery({ ...filters.value, page });
  }
}

function changeSize(size: number) {
  if (!isFetching.value && filters.value.size !== size) {
    void openQuery({ ...filters.value, size, page: 1 });
  }
}

function detailPath(id: string) {
  return {
    path: "/mcp-services/" + encodeURIComponent(id),
    query: mcpDirectoryQuery(filters.value),
  };
}

function refresh() {
  void queryClient.invalidateQueries({ queryKey: mcpUsageKeys.all });
  void refetch();
}

function authorize(service: McpServiceVO) {
  if (!manageable.value) return;
  authResourceId.value = service.id;
  authDialogVisible.value = true;
}

async function remove(service: McpServiceVO) {
  if (!manageable.value) return;
  if (
    !(await confirm({
      title: t("mcpService.directory.deleteTitle"),
      description: t("mcpService.directory.deleteDescription", { name: service.name }),
      confirmText: t("common.delete"),
      tone: "danger",
    }))
  )
    return;

  try {
    await deleteMcpService(service.id);
    ElMessage.success(t("mcpService.deleteSuccess"));
    await Promise.all([
      queryClient.invalidateQueries({ queryKey: mcpDirectoryKeys.all }),
      queryClient.invalidateQueries({ queryKey: workbenchKeys.all }),
    ]);
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  }
}

function handleDialogSuccess(id: string) {
  dialogVisible.value = false;
  void queryClient.invalidateQueries({ queryKey: mcpDirectoryKeys.all });
  void queryClient.invalidateQueries({ queryKey: workbenchKeys.all });
  void router.push(detailPath(id));
}
</script>

<template>
  <ListPageShell fill-available>
    <template #heading>
      <DetailPageShell
        :breadcrumbs="[
          { label: t('layout.side.groups.delivery') },
          { label: t('mcpService.title') },
        ]"
        :title="t('mcpService.title')"
        :description="t('mcpService.listSubtitle')"
      >
        <template #actions>
          <Button type="button" @click="dialogVisible = true">
            <Plus :size="16" :stroke-width="1.75" aria-hidden="true" />
            {{ t("mcpService.createButton") }}
          </Button>
        </template>
      </DetailPageShell>
    </template>
    <DataTableShell
      catalog
      :viewport-label="t('mcpService.title')"
      :viewport-key="route.fullPath"
      :total="invalidPage ? 0 : total"
      :page="filters.page"
      :page-size="filters.size"
      :pagination-disabled="isFetching"
      :frameless="viewMode === 'cards'"
      @page-change="changePage"
      @page-size-change="changeSize"
    >
      <template #toolbar>
        <ListToolbar
          v-model="searchKeyword"
          catalog
          class="mcp-directory-toolbar"
          :placeholder="t('mcpService.searchPlaceholder')"
          @search="handleSearch"
          @clear="clearSearch"
        >
          <template #actions>
            <div
              class="directory-filters"
              role="group"
              :aria-label="t('mcpService.directory.filtersLabel')"
            >
              <DropdownMenu>
                <DropdownMenuTrigger as-child>
                  <Button
                    type="button"
                    variant="outline"
                    class="directory-filter"
                    :aria-label="t('mcpService.directory.statusFilter', { status: statusLabel })"
                  >
                    {{ statusLabel }}
                    <ChevronDown :size="13" :stroke-width="1.75" aria-hidden="true" />
                  </Button>
                </DropdownMenuTrigger>
                <DropdownMenuContent align="start">
                  <DropdownMenuRadioGroup
                    :model-value="filters.status"
                    @update:model-value="changeStatus"
                  >
                    <DropdownMenuRadioItem
                      v-for="option in statusOptions"
                      :key="option.value"
                      :value="option.value"
                      >{{ option.label }}</DropdownMenuRadioItem
                    >
                  </DropdownMenuRadioGroup>
                </DropdownMenuContent>
              </DropdownMenu>
              <Button
                type="button"
                variant="outline"
                class="directory-filter"
                :aria-pressed="filters.manage"
                :title="t('mcpService.directory.manageHint')"
                @click="openQuery({ ...filters, manage: !filters.manage, page: 1 })"
              >
                <Shield :size="15" :stroke-width="1.75" aria-hidden="true" />
                {{ t("mcpService.directory.manageOnly") }}
              </Button>
            </div>
            <div class="directory-view">
              <ViewModeToggle v-model="viewMode" />
              <Button
                type="button"
                variant="outline"
                size="icon"
                class="directory-refresh"
                :disabled="isFetching"
                :aria-label="t('common.refresh')"
                :title="t('common.refresh')"
                @click="refresh"
              >
                <LoaderCircle
                  v-if="isFetching"
                  :size="16"
                  class="animate-spin"
                  aria-hidden="true"
                />
                <RefreshCw v-else :size="16" :stroke-width="1.75" aria-hidden="true" />
              </Button>
            </div>
          </template>
        </ListToolbar>
      </template>

      <div
        v-if="isPending || (invalidPage && !isError)"
        role="status"
        aria-busy="true"
        :aria-label="t('mcpService.directory.loading')"
      >
        <div v-for="index in 4" :key="index" class="directory-skeleton">
          <Skeleton class="h-4 w-full" />
          <Skeleton class="h-4 w-full" />
          <Skeleton class="h-4 w-full" />
        </div>
      </div>
      <CollectionFeedback
        v-else-if="isError && !stale"
        kind="error"
        :title="t('mcpService.directory.loadFailed')"
        :description="t('mcpService.directory.loadFailedHint')"
      >
        <Button type="button" variant="outline" :disabled="isFetching" @click="refetch()">
          {{ t("mcpService.directory.retry") }}
        </Button>
      </CollectionFeedback>
      <CollectionFeedback
        v-else-if="!services.length"
        :kind="filtered ? 'filtered' : 'empty'"
        :title="t(filtered ? 'mcpService.emptySearchResult' : 'mcpService.emptyList')"
        :description="
          t(filtered ? 'mcpService.directory.filteredHint' : 'mcpService.directory.emptyHint')
        "
      >
        <Button v-if="filtered" type="button" variant="outline" @click="clearFilters">
          {{ t("mcpService.directory.clearFilters") }}
        </Button>
      </CollectionFeedback>
      <template v-else>
        <div v-if="stale" class="directory-stale" role="status">
          <span class="flex items-center gap-2">
            <CircleAlert :size="16" :stroke-width="1.75" aria-hidden="true" />
            {{ t("mcpService.directory.stale") }}
          </span>
          <Button
            type="button"
            variant="outline"
            size="sm"
            :disabled="isFetching"
            @click="refetch()"
          >
            {{ t("mcpService.directory.retry") }}
          </Button>
        </div>
        <McpServiceCardGrid
          v-if="viewMode === 'cards'"
          :services="services"
          :to="detailPath"
          :manageable="manageable"
          @authorize="authorize"
          @delete="remove"
        />
        <McpServiceTable
          v-else
          :data="services"
          :to="detailPath"
          :manageable="manageable"
          @authorize="authorize"
          @delete="remove"
        />
      </template>
    </DataTableShell>

    <AuthDialog
      v-model:visible="authDialogVisible"
      resource-type="MCP_SERVICE"
      :resource-id="authResourceId"
    />
    <McpServiceDialog v-model="dialogVisible" @success="handleDialogSuccess" />
  </ListPageShell>
</template>

<style scoped>
.directory-filters,
.directory-view {
  display: flex;
  min-width: 0;
  align-items: center;
  gap: 4px;
}
.directory-filter[aria-pressed="true"] {
  border-color: var(--focus-ring);
  color: var(--brand-link);
}
.directory-skeleton {
  display: grid;
  min-height: 48px;
  grid-template-columns: minmax(80px, 2fr) repeat(2, minmax(30px, 1fr));
  align-items: center;
  gap: 16px;
  padding: 8px 16px;
}
.directory-skeleton + .directory-skeleton {
  border-block-start: 1px solid var(--stroke-default);
}
.directory-stale {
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
.directory-stale :deep(svg) {
  flex-shrink: 0;
  color: var(--status-warning);
}
@media (width < 768px) {
  .mcp-directory-toolbar :deep(.console-toolbar-controls) {
    flex-basis: 100%;
  }
  .mcp-directory-toolbar :deep(.console-toolbar-actions) {
    width: 100%;
    justify-content: space-between;
    flex-wrap: wrap;
    gap: 4px;
  }
  .directory-filters {
    flex-wrap: wrap;
  }
  .directory-filter {
    min-height: var(--list-row-height);
    padding-inline: 9px;
  }
  .directory-refresh {
    min-height: 40px;
    min-width: 40px;
  }
}
</style>
