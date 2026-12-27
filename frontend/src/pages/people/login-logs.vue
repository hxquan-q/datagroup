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
import { listLoginLogs, type LoginLogQuery, type LoginResult } from "~/api/people";
import { peopleKeys } from "~/api/query-keys";
import CollectionFeedback from "~/components/common/CollectionFeedback.vue";
import DataTableShell from "~/components/common/DataTableShell.vue";
import ListToolbar from "~/components/common/ListToolbar.vue";
import LoginLogTable from "~/components/people/LoginLogTable.vue";
import { LOGIN_RESULT_OPTIONS } from "~/components/people/peopleFormat";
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

const ALL_RESULTS = "__all_results__";

const { t } = useI18n();
const route = useRoute();
const router = useRouter();
const { filters, keyword, navigate } = useSectionCatalog();

const result = computed<LoginResult | undefined>(() => {
  const value = singleQueryValue(route.query.result);
  return (LOGIN_RESULT_OPTIONS as readonly string[]).includes(value)
    ? (value as LoginResult)
    : undefined;
});
const selectedResult = computed(() => result.value || ALL_RESULTS);

const logQuery = computed<LoginLogQuery>(() => ({
  page: filters.value.page,
  size: filters.value.size,
  keyword: filters.value.q || undefined,
  result: result.value,
}));

const {
  data: logsData,
  isError: logsFailed,
  isFetching: logsFetching,
  isPending: logsPending,
  refetch: refetchLogs,
} = useQuery({
  queryKey: computed(() => peopleKeys.loginLogs(logQuery.value)),
  queryFn: ({ signal }) => listLoginLogs(logQuery.value, signal),
  placeholderData: keepPreviousData,
  staleTime: 0,
  meta: { inlineError: true },
});

const logs = computed(() => logsData.value?.data ?? []);
const total = computed(() => logsData.value?.total ?? 0);
const stale = computed(() => logsFailed.value && logs.value.length > 0);
const lastPage = computed(() => maxCatalogPage(total.value, filters.value.size));
const invalidPage = computed(() => Boolean(logsData.value && filters.value.page > lastPage.value));
const hasFilters = computed(() => Boolean(filters.value.q || result.value));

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

function changeResult(value: unknown) {
  const next = value === ALL_RESULTS || value == null ? "" : String(value);
  if (next === (result.value || "")) return;
  void router.push({
    path: route.path,
    query: { ...route.query, result: next || undefined, page: undefined },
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
      :viewport-label="t('people.loginLogs.tableLabel')"
      :viewport-key="route.fullPath"
      :total="invalidPage ? 0 : total"
      :page="filters.page"
      :page-size="filters.size"
      :loading="logsFetching"
      :pagination-disabled="logsFetching"
      :skeleton="logsPending || (invalidPage && !logsFailed)"
      :skeleton-label="t('people.loginLogs.loading')"
      @page-change="changePage"
      @page-size-change="changeSize"
    >
      <template #toolbar>
        <ListToolbar
          v-model="keyword"
          catalog
          :placeholder="t('people.loginLogs.searchPlaceholder')"
          @search="submitSearch"
          @clear="clearSearch"
        >
          <Select :model-value="selectedResult" @update:model-value="changeResult">
            <SelectTrigger
              :aria-label="t('people.loginLogs.resultFilter')"
              class="log-result-filter"
            >
              <SelectValue :placeholder="t('people.loginLogs.allResults')" />
            </SelectTrigger>
            <SelectContent>
              <SelectItem :value="ALL_RESULTS">{{ t("people.loginLogs.allResults") }}</SelectItem>
              <SelectItem v-for="item in LOGIN_RESULT_OPTIONS" :key="item" :value="item">
                {{ t(`people.loginResult.${item}`) }}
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
        :title="t('people.loginLogs.loadFailed')"
        :description="t('people.loginLogs.loadFailedHint')"
      >
        <Button type="button" variant="outline" :disabled="logsFetching" @click="refetchLogs()">
          {{ t("common.refresh") }}
        </Button>
      </CollectionFeedback>
      <CollectionFeedback
        v-else-if="!logs.length"
        :kind="hasFilters ? 'filtered' : 'empty'"
        :title="t(hasFilters ? 'people.loginLogs.emptyFiltered' : 'people.loginLogs.emptyList')"
        :description="
          t(hasFilters ? 'people.loginLogs.emptyFilteredHint' : 'people.loginLogs.emptyHint')
        "
      >
        <Button v-if="hasFilters" type="button" variant="outline" @click="resetFilters">
          {{ t("people.loginLogs.clearFilters") }}
        </Button>
      </CollectionFeedback>
      <template v-else>
        <div v-if="stale" class="people-stale" role="status">
          <span class="people-stale-text">
            <CircleAlert :size="16" :stroke-width="1.75" aria-hidden="true" />
            {{ t("people.loginLogs.stale") }}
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
        <LoginLogTable :logs="logs" />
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

.log-result-filter {
  width: 116px;
  flex: none;
}

@media (width < 768px) {
  .log-result-filter {
    height: 40px;
  }
}
</style>
