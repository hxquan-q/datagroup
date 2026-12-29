<route lang="yaml">
meta:
  admin: true
</route>

<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { useElementSize } from "@vueuse/core";
import { useI18n } from "vue-i18n";
import { useRoute, useRouter } from "vue-router";
import { keepPreviousData, useQuery, useQueryClient } from "@tanstack/vue-query";
import { CircleAlert, Upload } from "@lucide/vue";
import { listDepartmentTree, listUsers, type UserListQuery } from "~/api/people";
import { peopleKeys } from "~/api/query-keys";
import CollectionFeedback from "~/components/common/CollectionFeedback.vue";
import DataTableShell from "~/components/common/DataTableShell.vue";
import ListToolbar from "~/components/common/ListToolbar.vue";
import WorkSurface from "~/components/common/WorkSurface.vue";
import WorkspaceColumns from "~/components/common/WorkspaceColumns.vue";
import DepartmentTreePanel from "~/components/people/DepartmentTreePanel.vue";
import {
  departmentFilterFromQuery,
  departmentFilterParams,
  departmentFilterQuery,
  type DepartmentFilter,
} from "~/components/people/departmentTree";
import ImportUsersDialog from "~/components/people/ImportUsersDialog.vue";
import UserDetailPanel from "~/components/people/UserDetailPanel.vue";
import UserTable from "~/components/people/UserTable.vue";
import { Button } from "~/components/ui/button";
import { Skeleton } from "~/components/ui/skeleton";
import { useSectionCatalog } from "~/composables/useSectionCatalog";
import { useAuthStore } from "~/stores/auth";

const { t } = useI18n();
const route = useRoute();
const router = useRouter();
const queryClient = useQueryClient();
const auth = useAuthStore();
const { filters, keyword, submitSearch, clearSearch, serverPagination } = useSectionCatalog();

const columnsRef = ref<{ $el?: HTMLElement } | null>(null);
const { width: columnsWidth } = useElementSize(() => columnsRef.value?.$el ?? null);
const viewportLabel = computed(() =>
  columnsWidth.value >= 1024 ? t("people.users.tableLabel") : undefined,
);

const selectedFilter = computed(() => departmentFilterFromQuery(route.query));
const currentUserId = computed(() => auth.user?.id);

const userQuery = computed<UserListQuery>(() => ({
  page: filters.value.page,
  size: filters.value.size,
  keyword: filters.value.q || undefined,
  ...departmentFilterParams(selectedFilter.value),
}));

const {
  data: usersData,
  isError: usersFailed,
  isFetching: usersFetching,
  isPending: usersPending,
  refetch: refetchUsers,
} = useQuery({
  queryKey: computed(() => peopleKeys.userList(userQuery.value)),
  queryFn: ({ signal }) => listUsers(userQuery.value, signal),
  placeholderData: keepPreviousData,
  staleTime: 0,
  meta: { inlineError: true },
});

const {
  data: departmentData,
  isPending: deptTreePending,
  isError: deptTreeFailed,
  refetch: refetchDeptTree,
} = useQuery({
  queryKey: peopleKeys.departmentTree(),
  queryFn: ({ signal }) => listDepartmentTree(signal),
  staleTime: 60_000,
  meta: { inlineError: true },
});

const departmentRows = computed(() => departmentData.value ?? []);
const users = computed(() => usersData.value?.data ?? []);
const { total, correctingPage, changePage, changeSize } = serverPagination(
  usersData,
  usersFetching,
  usersFailed,
);
const stale = computed(() => usersFailed.value && users.value.length > 0);

const selectedId = ref<string | null>(null);
watch(
  users,
  (list) => {
    if (!list.length) {
      selectedId.value = null;
      return;
    }
    if (!selectedId.value || !list.some((user) => user.id === selectedId.value)) {
      selectedId.value = list[0]?.id ?? null;
    }
  },
  { immediate: true },
);
const selectedUser = computed(
  () => users.value.find((user) => user.id === selectedId.value) ?? null,
);

const hasFilters = computed(() => Boolean(filters.value.q) || selectedFilter.value.kind !== "all");

function selectDepartment(next: DepartmentFilter) {
  void router.push({
    path: route.path,
    query: {
      ...route.query,
      org: undefined,
      dept: undefined,
      unassigned_org: undefined,
      unassigned_dept: undefined,
      ...departmentFilterQuery(next),
      page: undefined,
    },
  });
}

function resetFilters() {
  keyword.value = "";
  void router.push({ path: route.path });
}

const importOpen = ref(false);

function imported() {
  void queryClient.invalidateQueries({ queryKey: peopleKeys.all });
}
</script>

<template>
  <WorkspaceColumns
    ref="columnsRef"
    :columns="['220px', 'minmax(0, 1fr)', 'minmax(280px, 320px)']"
    :collapse="1024"
    gap="16"
    fill-available
  >
    <DepartmentTreePanel
      :rows="departmentRows"
      :selected="selectedFilter"
      :loading="deptTreePending"
      :failed="deptTreeFailed"
      @update:selected="selectDepartment"
      @retry="refetchDeptTree()"
    />

    <DataTableShell
      catalog
      class="people-list-panel"
      :viewport-label="viewportLabel"
      :viewport-key="route.fullPath"
      :total="total"
      :page="filters.page"
      :page-size="filters.size"
      :loading="usersFetching"
      :pagination-disabled="usersFetching"
      :skeleton="usersPending || correctingPage"
      :skeleton-label="t('people.users.loading')"
      @page-change="changePage"
      @page-size-change="changeSize"
    >
      <template #toolbar>
        <ListToolbar
          v-model="keyword"
          catalog
          :placeholder="t('people.users.searchPlaceholder')"
          @search="submitSearch(refetchUsers)"
          @clear="clearSearch"
        >
          <template #actions>
            <Button type="button" variant="outline" size="sm" @click="importOpen = true">
              <Upload :size="16" :stroke-width="1.75" aria-hidden="true" />
              {{ t("people.users.import") }}
            </Button>
          </template>
        </ListToolbar>
      </template>

      <CollectionFeedback
        v-if="usersFailed && !stale"
        kind="error"
        :title="t('people.users.loadFailed')"
        :description="t('people.users.loadFailedHint')"
      >
        <Button type="button" variant="outline" :disabled="usersFetching" @click="refetchUsers()">
          {{ t("common.refresh") }}
        </Button>
      </CollectionFeedback>
      <CollectionFeedback
        v-else-if="!users.length"
        :kind="hasFilters ? 'filtered' : 'empty'"
        :title="t(hasFilters ? 'people.users.emptyFiltered' : 'people.users.emptyList')"
        :description="t(hasFilters ? 'people.users.emptyFilteredHint' : 'people.users.emptyHint')"
      >
        <Button v-if="hasFilters" type="button" variant="outline" @click="resetFilters">
          {{ t("people.users.clearFilters") }}
        </Button>
      </CollectionFeedback>
      <template v-else>
        <div v-if="stale" class="people-stale" role="status">
          <span class="people-stale-text">
            <CircleAlert :size="16" :stroke-width="1.75" aria-hidden="true" />
            {{ t("people.users.stale") }}
          </span>
          <Button
            type="button"
            variant="outline"
            size="sm"
            :disabled="usersFetching"
            @click="refetchUsers()"
          >
            {{ t("common.refresh") }}
          </Button>
        </div>
        <UserTable :users="users" :selected-id="selectedId" @select="selectedId = $event" />
      </template>
    </DataTableShell>

    <UserDetailPanel
      v-if="selectedUser"
      :key="selectedUser.id"
      :user="selectedUser"
      :current-user-id="currentUserId"
    />
    <WorkSurface v-else as="div" class="people-detail">
      <div
        v-if="usersPending"
        class="grid gap-2"
        role="status"
        :aria-label="t('people.detail.loading')"
      >
        <Skeleton class="h-6 w-1/2 motion-reduce:animate-none" aria-hidden="true" />
        <Skeleton class="h-4 w-2/3 motion-reduce:animate-none" aria-hidden="true" />
        <Skeleton class="h-4 w-1/2 motion-reduce:animate-none" aria-hidden="true" />
      </div>
      <CollectionFeedback
        v-else
        kind="empty"
        :title="t('people.detail.noSelectionTitle')"
        :description="t('people.detail.noSelectionDescription')"
      />
    </WorkSurface>
  </WorkspaceColumns>

  <ImportUsersDialog v-model="importOpen" @imported="imported" />
</template>

<style scoped>
[data-section-bounded-content] .people-list-panel,
[data-section-bounded-content] .people-detail {
  min-block-size: 0;
}

[data-section-bounded-content] .people-detail {
  overflow: auto;
}
</style>
