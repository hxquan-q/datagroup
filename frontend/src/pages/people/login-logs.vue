<route lang="yaml">
meta:
  admin: true
</route>

<script setup lang="ts">
import { computed } from "vue";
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
import { singleQueryValue } from "~/utils/catalog-query";

const ALL_RESULTS = "__all_results__";

const { t } = useI18n();
const route = useRoute();
const router = useRouter();
const { filters, keyword, submitSearch, clearSearch, serverPagination } = useSectionCatalog();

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
const { total, correctingPage, changePage, changeSize } = serverPagination(
  logsData,
  logsFetching,
  logsFailed,
);
const stale = computed(() => logsFailed.value && logs.value.length > 0);
const hasFilters = computed(() => Boolean(filters.value.q || result.value));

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
</script>

<template>
  <div class="people-log-page section-catalog">
    <DataTableShell
      catalog
      class="people-log-shell"
      :viewport-label="t('people.loginLogs.tableLabel')"
      :viewport-key="route.fullPath"
      :total="total"
      :page="filters.page"
      :page-size="filters.size"
      :loading="logsFetching"
      :pagination-disabled="logsFetching"
      :skeleton="logsPending || correctingPage"
      :skeleton-label="t('people.loginLogs.loading')"
      @page-change="changePage"
      @page-size-change="changeSize"
    >
      <template #toolbar>
        <ListToolbar
          v-model="keyword"
          catalog
          :placeholder="t('people.loginLogs.searchPlaceholder')"
          @search="submitSearch(refetchLogs)"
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
