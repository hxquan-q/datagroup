<script setup lang="ts">
import { computed, ref } from "vue";
import { useLocalStorage } from "@vueuse/core";
import { useQuery, useQueryClient } from "@tanstack/vue-query";
import { toast } from "vue-sonner";
import { useI18n } from "vue-i18n";
import { useRoute, useRouter } from "vue-router";
import { ChevronDown, CircleAlert, LoaderCircle, Plus, RefreshCw, Shield } from "@lucide/vue";
import type { McpServiceVO } from "~/api/mcp-service";
import { notifyError } from "~/api/http";
import { deleteMcpService, listMcpServices } from "~/api/mcp-service";
import { mcpDirectoryKeys, mcpUsageKeys, workbenchKeys } from "~/api/query-keys";
import CollectionFeedback from "~/components/common/CollectionFeedback.vue";
import DataTableShell from "~/components/common/DataTableShell.vue";
import ListToolbar from "~/components/common/ListToolbar.vue";
import ViewModeToggle from "~/components/common/ViewModeToggle.vue";
import McpServiceCardGrid from "~/components/mcp-service/McpServiceCardGrid.vue";
import McpServiceTable from "~/components/mcp-service/McpServiceTable.vue";
import {
  mcpDirectoryQuery,
  mcpPersonalPath,
  readMcpDirectoryOptions,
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
import { confirm } from "~/composables/confirm";
import { useAuthStore } from "~/stores/auth";
import { useSectionCatalog } from "~/composables/useSectionCatalog";

const { t } = useI18n();
const route = useRoute();
const router = useRouter();
const queryClient = useQueryClient();
const auth = useAuthStore();

const dialogVisible = ref(false);
const viewMode = useLocalStorage<"table" | "cards">("xiaoai.mcpServices.view", "table");
const canManage = computed(() => auth.isAdmin);

const {
  filters: catalog,
  keyword: searchKeyword,
  submitSearch,
  clearSearch,
  serverPagination,
} = useSectionCatalog();
const filters = computed<McpDirectoryQuery>(() => ({
  ...catalog.value,
  ...(canManage.value ? readMcpDirectoryOptions(route.query) : { status: "", manage: false }),
}));
const filtered = computed(() => Boolean(filters.value.q || filters.value.status));
const showCards = computed(() => canManage.value && viewMode.value === "cards");

const statusOptions = computed<{ label: string; value: McpDirectoryQuery["status"] }[]>(() => [
  { label: t("mcpService.status.all"), value: "" },
  { label: t("mcpService.status.draft"), value: "DRAFT" },
  { label: t("mcpService.status.published"), value: "PUBLISHED" },
  { label: t("mcpService.status.disabled"), value: "DISABLED" },
]);
const statusLabel = computed(
  () => statusOptions.value.find((option) => option.value === filters.value.status)?.label,
);

function openQuery(next: McpDirectoryQuery) {
  return router.push({
    path: route.path,
    hash: route.hash,
    query: { ...route.query, ...mcpDirectoryQuery(next) },
  });
}

const { data, isFetching, isPending, isError, refetch } = useQuery({
  queryKey: computed(() =>
    mcpDirectoryKeys.list(filters.value, canManage.value ? "admin" : "personal"),
  ),
  queryFn: ({ queryKey: [, { page, size, q, status }, role], signal }) =>
    listMcpServices(
      page,
      size,
      q || undefined,
      role === "personal" ? "PUBLISHED" : status || undefined,
      signal,
    ),
  staleTime: 0,
  refetchOnWindowFocus: () => !canManage.value,
  meta: { inlineError: true },
});

const services = computed(() => {
  const rows = data.value?.data ?? [];
  return canManage.value ? rows : rows.filter((row) => row.status === "PUBLISHED");
});
const { total, correctingPage, changePage, changeSize } = serverPagination(
  data,
  isFetching,
  isError,
);
const stale = computed(() => canManage.value && isError.value && services.value.length > 0);
// The manage toggle reveals row actions while the current list is fresh; it never filters rows.
const manageable = computed(
  () => canManage.value && filters.value.manage && !isFetching.value && !isError.value,
);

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

function detailPath(id: string) {
  return {
    path: canManage.value ? "/mcp-services/" + encodeURIComponent(id) : mcpPersonalPath(id),
    query: mcpDirectoryQuery(filters.value),
  };
}

function personalConnectionPath(id: string) {
  return {
    path: mcpPersonalPath(id),
    query: { ...mcpDirectoryQuery(filters.value), tab: "connect" },
  };
}

function refresh() {
  if (canManage.value) void queryClient.invalidateQueries({ queryKey: mcpUsageKeys.all });
  void refetch();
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
    toast.success(t("mcpService.deleteSuccess"));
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
      >
        <template v-if="canManage" #actions>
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
      :total="total"
      :page="filters.page"
      :page-size="filters.size"
      :pagination-disabled="isFetching"
      :frameless="showCards"
      :skeleton="isPending || correctingPage"
      :skeleton-label="t('mcpService.directory.loading')"
      :skeleton-variant="showCards ? 'cards' : 'table'"
      @page-change="changePage"
      @page-size-change="changeSize"
    >
      <template #toolbar>
        <ListToolbar
          v-model="searchKeyword"
          catalog
          class="mcp-directory-toolbar"
          :placeholder="
            t(canManage ? 'mcpService.searchPlaceholder' : 'mcpService.personal.search')
          "
          @search="submitSearch(refetch)"
          @clear="clearSearch()"
        >
          <template #actions>
            <div
              v-if="canManage"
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
              <ViewModeToggle v-if="canManage" v-model="viewMode" />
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

      <CollectionFeedback
        v-if="isError && !stale"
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
        :title="
          t(
            filtered
              ? 'mcpService.emptySearchResult'
              : canManage
                ? 'mcpService.emptyList'
                : 'mcpService.personal.emptyDirectory',
          )
        "
        :description="
          t(
            filtered
              ? 'mcpService.directory.filteredHint'
              : canManage
                ? 'mcpService.directory.emptyHint'
                : 'mcpService.personal.emptyDirectoryHint',
          )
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
          v-if="showCards"
          :services="services"
          :to="detailPath"
          :manageable="manageable"
          @delete="remove"
        />
        <McpServiceTable
          v-else
          :data="services"
          :to="detailPath"
          :personal-connection-to="canManage ? undefined : personalConnectionPath"
          :manageable="manageable"
          @delete="remove"
        />
      </template>
    </DataTableShell>

    <McpServiceDialog v-if="canManage" v-model="dialogVisible" @success="handleDialogSuccess" />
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
