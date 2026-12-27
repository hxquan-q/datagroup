<route lang="yaml">
meta:
  admin: true
</route>

<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import { useRoute, useRouter } from "vue-router";
import { keepPreviousData, useQuery, useQueryClient } from "@tanstack/vue-query";
import { useElementSize } from "@vueuse/core";
import { CircleAlert, Upload } from "@lucide/vue";
import { allPages } from "~/api/http";
import { listUsers, type UserListQuery } from "~/api/people";
import { peopleKeys } from "~/api/query-keys";
import CollectionFeedback from "~/components/common/CollectionFeedback.vue";
import DataTableShell from "~/components/common/DataTableShell.vue";
import ListToolbar from "~/components/common/ListToolbar.vue";
import WorkspaceColumns from "~/components/common/WorkspaceColumns.vue";
import WorkSurface from "~/components/common/WorkSurface.vue";
import ImportUsersDialog from "~/components/people/ImportUsersDialog.vue";
import UserDetailPanel from "~/components/people/UserDetailPanel.vue";
import UserTable from "~/components/people/UserTable.vue";
import { Button } from "~/components/ui/button";
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "~/components/ui/select";
import { Skeleton } from "~/components/ui/skeleton";
import { useSectionCatalog } from "~/composables/useSectionCatalog";
import { useAuthStore } from "~/stores/auth";
import { maxCatalogPage, singleQueryValue } from "~/utils/catalog-query";

const ALL_DEPTS = "__all_departments__";

const { t } = useI18n();
const route = useRoute();
const router = useRouter();
const queryClient = useQueryClient();
const auth = useAuthStore();
const { filters, keyword, navigate } = useSectionCatalog();

const collapseAt = 900;
const container = ref<HTMLElement>();
const { width } = useElementSize(container);

const dept = computed(() => singleQueryValue(route.query.dept));
const selectedDept = computed(() => dept.value || ALL_DEPTS);
const currentUserId = computed(() => auth.user?.id);

const userQuery = computed<UserListQuery>(() => ({
  page: filters.value.page,
  size: filters.value.size,
  keyword: filters.value.q || undefined,
  dept: dept.value || undefined,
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

const { data: departmentsData, isError: departmentsFailed } = useQuery({
  queryKey: peopleKeys.departments(),
  queryFn: async ({ signal }) => {
    const rows = await allPages((page) => listUsers({ page, size: 100 }, signal));
    return [
      ...new Set(
        rows.map((user) => user.dept?.trim()).filter((value): value is string => Boolean(value)),
      ),
    ].sort((left, right) => left.localeCompare(right));
  },
  staleTime: 60_000,
  meta: { inlineError: true },
});

const users = computed(() => usersData.value?.data ?? []);
const total = computed(() => usersData.value?.total ?? 0);
const stale = computed(() => usersFailed.value && users.value.length > 0);
const lastPage = computed(() => maxCatalogPage(total.value, filters.value.size));
const invalidPage = computed(() => Boolean(usersData.value && filters.value.page > lastPage.value));

const departmentOptions = computed(() => {
  const options = departmentsData.value ?? [];
  return dept.value && !options.includes(dept.value) ? [...options, dept.value] : options;
});
const departmentsMissing = computed(() => departmentsFailed.value && !departmentsData.value);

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

watch(
  [invalidPage, lastPage, usersFetching, usersFailed],
  ([invalid, page, fetching, failed]) => {
    if (invalid && !fetching && !failed) void navigate({ ...filters.value, page }, true);
  },
  { immediate: true },
);

const hasFilters = computed(() => Boolean(filters.value.q || dept.value));

function submitSearch() {
  const q = keyword.value.trim();
  keyword.value = q;
  if (q === filters.value.q && filters.value.page === 1) void refetchUsers();
  else void navigate({ ...filters.value, q, page: 1 });
}

function clearSearch() {
  keyword.value = "";
  if (filters.value.q || filters.value.page !== 1) {
    void navigate({ ...filters.value, q: "", page: 1 });
  }
}

function changeDept(value: unknown) {
  const next = value === ALL_DEPTS || value == null ? "" : String(value);
  if (next === dept.value) return;
  void router.push({
    path: route.path,
    query: { ...route.query, dept: next || undefined, page: undefined },
  });
}

function resetFilters() {
  void router.push({ path: route.path });
}

function changePage(page: number) {
  if (!usersFetching.value && !invalidPage.value && filters.value.page !== page) {
    void navigate({ ...filters.value, page });
  }
}

function changeSize(size: number) {
  if (!usersFetching.value && filters.value.size !== size) {
    void navigate({ ...filters.value, size, page: 1 });
  }
}

const importOpen = ref(false);

function imported() {
  void queryClient.invalidateQueries({ queryKey: peopleKeys.all });
}
</script>

<template>
  <div ref="container" class="people-page section-catalog">
    <WorkspaceColumns
      :columns="['minmax(0, 1fr)', 'minmax(300px, 360px)']"
      :collapse="collapseAt"
      fill-available
      gap="16"
    >
      <DataTableShell
        catalog
        class="people-list-panel"
        :viewport-label="width >= collapseAt ? t('people.users.tableLabel') : undefined"
        :viewport-key="route.fullPath"
        :total="invalidPage ? 0 : total"
        :page="filters.page"
        :page-size="filters.size"
        :loading="usersFetching"
        :pagination-disabled="usersFetching"
        :skeleton="usersPending || (invalidPage && !usersFailed)"
        :skeleton-label="t('people.users.loading')"
        @page-change="changePage"
        @page-size-change="changeSize"
      >
        <template #toolbar>
          <ListToolbar
            v-model="keyword"
            catalog
            :placeholder="t('people.users.searchPlaceholder')"
            @search="submitSearch"
            @clear="clearSearch"
          >
            <Select :model-value="selectedDept" @update:model-value="changeDept">
              <SelectTrigger :aria-label="t('people.users.deptFilter')" class="users-dept-filter">
                <SelectValue :placeholder="t('people.users.allDepts')" />
              </SelectTrigger>
              <SelectContent>
                <SelectItem :value="ALL_DEPTS">{{ t("people.users.allDepts") }}</SelectItem>
                <SelectItem v-for="item in departmentOptions" :key="item" :value="item">
                  {{ item }}
                </SelectItem>
              </SelectContent>
            </Select>
            <span
              v-if="departmentsMissing"
              class="users-dept-failed"
              role="status"
              :title="t('people.users.deptOptionsFailed')"
            >
              {{ t("people.users.deptOptionsFailed") }}
            </span>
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
  </div>
</template>

<style scoped>
.people-page,
.people-list-panel {
  min-width: 0;
}

.people-detail {
  min-block-size: 100%;
}

.people-stale {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px 16px;
  padding: 8px 12px;
  border-block-end: 1px solid var(--stroke-default);
  background: var(--surface-subtle);
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}

.people-stale-text {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.people-stale-text :deep(svg) {
  flex: none;
  color: var(--status-warning);
}

.users-dept-filter {
  width: 112px;
  flex: none;
}

.users-dept-failed {
  flex: none;
  color: var(--status-warning);
  font-size: var(--font-size-support);
  white-space: nowrap;
}

@media (width < 768px) {
  .users-dept-filter {
    height: 40px;
  }
}
</style>
