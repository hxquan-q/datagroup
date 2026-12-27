<route lang="yaml">
meta:
  admin: true
</route>

<script setup lang="ts">
import { computed, watch } from "vue";
import { useI18n } from "vue-i18n";
import { useRoute, useRouter } from "vue-router";
import { keepPreviousData, useQuery } from "@tanstack/vue-query";
import { CircleAlert, RefreshCw } from "@lucide/vue";
import {
  listAdminAuditLogs,
  listUserGroups,
  type AdminAuditLogQuery,
  type AuditAction,
} from "~/api/people";
import { peopleKeys } from "~/api/query-keys";
import CollectionFeedback from "~/components/common/CollectionFeedback.vue";
import DataTableShell from "~/components/common/DataTableShell.vue";
import ListToolbar from "~/components/common/ListToolbar.vue";
import AuditLogTable from "~/components/people/AuditLogTable.vue";
import { AUDIT_ACTION_OPTIONS } from "~/components/people/auditFormat";
import { displayGroupName } from "~/components/people/peopleFormat";
import { Button } from "~/components/ui/button";
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "~/components/ui/select";
import { useSectionCatalog } from "~/composables/useSectionCatalog";
import { maxCatalogPage, singleQueryValue } from "~/utils/catalog-query";

const ALL_ACTIONS = "__all_actions__";

const { t } = useI18n();
const translate = (key: string, params?: Record<string, unknown>) =>
  params ? t(key, params) : t(key);
const route = useRoute();
const router = useRouter();
const { filters, keyword, navigate } = useSectionCatalog();

const action = computed<AuditAction | undefined>(() => {
  const value = singleQueryValue(route.query.action);
  return (AUDIT_ACTION_OPTIONS as readonly string[]).includes(value)
    ? (value as AuditAction)
    : undefined;
});
const selectedAction = computed(() => action.value || ALL_ACTIONS);

const logQuery = computed<AdminAuditLogQuery>(() => ({
  page: filters.value.page,
  size: filters.value.size,
  keyword: filters.value.q || undefined,
  action: action.value,
}));

const {
  data: logsData,
  isError: logsFailed,
  isFetching: logsFetching,
  isPending: logsPending,
  refetch: refetchLogs,
} = useQuery({
  queryKey: computed(() => peopleKeys.auditLogs(logQuery.value)),
  queryFn: ({ signal }) => listAdminAuditLogs(logQuery.value, signal),
  placeholderData: keepPreviousData,
  staleTime: 0,
  meta: { inlineError: true },
});

const { data: groupsData } = useQuery({
  queryKey: peopleKeys.groupOptions(),
  queryFn: ({ signal }) => listUserGroups(undefined, signal),
  meta: { inlineError: true },
});

const groupNames = computed(
  () =>
    new Map(
      (groupsData.value ?? []).map((group) => [group.id, displayGroupName(group, translate)]),
    ),
);

const logs = computed(() => logsData.value?.data ?? []);
const total = computed(() => logsData.value?.total ?? 0);
const stale = computed(() => logsFailed.value && logs.value.length > 0);
const lastPage = computed(() => maxCatalogPage(total.value, filters.value.size));
const invalidPage = computed(() => Boolean(logsData.value && filters.value.page > lastPage.value));
const hasFilters = computed(() => Boolean(filters.value.q || action.value));

watch(
  [invalidPage, lastPage, logsFetching, logsFailed],
  ([invalid, page, fetching, failed]) => {
    if (invalid && !fetching && !failed) void navigate({ ...filters.value, page }, true);
  },
  { immediate: true },
);

function submitSearch() {
  const q = keyword.value.trim();
  keyword.value = q;
  if (q === filters.value.q && filters.value.page === 1) void refetchLogs();
  else void navigate({ ...filters.value, q, page: 1 });
}

function clearSearch() {
  keyword.value = "";
  if (filters.value.q || filters.value.page !== 1) {
    void navigate({ ...filters.value, q: "", page: 1 });
  }
}

function changeAction(value: unknown) {
  const next = value === ALL_ACTIONS || value == null ? "" : String(value);
  if (next === (action.value || "")) return;
  void router.push({
    path: route.path,
    query: { ...route.query, action: next || undefined, page: undefined },
  });
}

function resetFilters() {
  void router.push({ path: route.path });
}

function changePage(page: number) {
  if (!logsFetching.value && !invalidPage.value && filters.value.page !== page) {
    void navigate({ ...filters.value, page });
  }
}

function changeSize(size: number) {
  if (!logsFetching.value && filters.value.size !== size) {
    void navigate({ ...filters.value, size, page: 1 });
  }
}
</script>

<template>
  <div class="people-log-page section-catalog">
    <DataTableShell
      catalog
      class="people-log-shell"
      :viewport-label="t('people.auditLogs.tableLabel')"
      :viewport-key="route.fullPath"
      :total="invalidPage ? 0 : total"
      :page="filters.page"
      :page-size="filters.size"
      :loading="logsFetching"
      :pagination-disabled="logsFetching"
      :skeleton="logsPending || (invalidPage && !logsFailed)"
      :skeleton-label="t('people.auditLogs.loading')"
      @page-change="changePage"
      @page-size-change="changeSize"
    >
      <template #toolbar>
        <ListToolbar
          v-model="keyword"
          catalog
          :placeholder="t('people.auditLogs.searchPlaceholder')"
          @search="submitSearch"
          @clear="clearSearch"
        >
          <Select :model-value="selectedAction" @update:model-value="changeAction">
            <SelectTrigger
              :aria-label="t('people.auditLogs.actionFilter')"
              class="audit-action-filter"
            >
              <SelectValue :placeholder="t('people.auditLogs.allActions')" />
            </SelectTrigger>
            <SelectContent>
              <SelectItem :value="ALL_ACTIONS">{{ t("people.auditLogs.allActions") }}</SelectItem>
              <SelectItem v-for="item in AUDIT_ACTION_OPTIONS" :key="item" :value="item">
                {{ t(`people.audit.action.${item}`) }}
              </SelectItem>
            </SelectContent>
          </Select>
          <template #actions>
            <Button
              type="button"
              variant="outline"
              size="icon"
              :disabled="logsFetching"
              :aria-label="t('common.refresh')"
              :title="t('common.refresh')"
              @click="refetchLogs()"
            >
              <RefreshCw :size="16" :stroke-width="1.75" aria-hidden="true" />
            </Button>
          </template>
        </ListToolbar>
      </template>

      <CollectionFeedback
        v-if="logsFailed && !stale"
        kind="error"
        :title="t('people.auditLogs.loadFailed')"
        :description="t('people.auditLogs.loadFailedHint')"
      >
        <Button type="button" variant="outline" :disabled="logsFetching" @click="refetchLogs()">
          {{ t("common.refresh") }}
        </Button>
      </CollectionFeedback>
      <CollectionFeedback
        v-else-if="!logs.length"
        :kind="hasFilters ? 'filtered' : 'empty'"
        :title="t(hasFilters ? 'people.auditLogs.emptyFiltered' : 'people.auditLogs.emptyList')"
        :description="
          t(hasFilters ? 'people.auditLogs.emptyFilteredHint' : 'people.auditLogs.emptyHint')
        "
      >
        <Button v-if="hasFilters" type="button" variant="outline" @click="resetFilters">
          {{ t("people.auditLogs.clearFilters") }}
        </Button>
      </CollectionFeedback>
      <template v-else>
        <div v-if="stale" class="people-stale" role="status">
          <span class="people-stale-text">
            <CircleAlert :size="16" :stroke-width="1.75" aria-hidden="true" />
            {{ t("people.auditLogs.stale") }}
          </span>
          <Button
            type="button"
            variant="outline"
            size="sm"
            :disabled="logsFetching"
            @click="refetchLogs()"
          >
            {{ t("common.refresh") }}
          </Button>
        </div>
        <AuditLogTable :logs="logs" :group-names="groupNames" />
      </template>
    </DataTableShell>
  </div>
</template>

<style scoped>
.people-log-page,
.people-log-shell {
  min-width: 0;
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

.audit-action-filter {
  width: 128px;
  flex: none;
}

@media (width < 768px) {
  .audit-action-filter {
    height: 40px;
  }
}
</style>
