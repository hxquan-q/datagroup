<script setup lang="ts">
import { computed, ref, useId, watch } from "vue";
import { useMediaQuery } from "@vueuse/core";
import { useQuery } from "@tanstack/vue-query";
import { useRoute } from "vue-router";
import { useI18n } from "vue-i18n";
import { get, normalizeError } from "~/api/http";
import { maxCatalogPage } from "~/utils/catalog-query";
import type { components } from "~/api/openapi.types";
import { formatDateTime } from "~/composables/datetime";
import SqlViewer from "~/components/common/editors/SqlViewer.vue";
import { Button } from "~/components/ui/button";
import { Input } from "~/components/ui/input";
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "~/components/ui/select";
import { Skeleton } from "~/components/ui/skeleton";
import { Dialog, DialogContent, DialogTitle } from "~/components/ui/dialog";

// The detail page passes service props to every tab; this tab reads the route instead.
defineOptions({ inheritAttrs: false });
const route = useRoute("/mcp-services/[id]/audit");
const { t, te } = useI18n();
const page = ref(1);
const pageSize = 10;
const total = ref(0);
const tool = ref("");
const toolDraft = ref("");
type AuditStatus = "all" | "SUCCESS" | "ERROR";
const status = ref<AuditStatus>("all");
const time = ref<[Date, Date]>();
const selectedSql = ref<string>();
type AuditPage = components["schemas"]["PageResponseMcpAuditEvent"];
const serviceId = computed(() => route.params.id);
const formId = useId();
const dateStartId = formId + "-start";
const dateEndId = formId + "-end";
const panel = ref<HTMLElement>();
const compact = useMediaQuery("(width < 768px)");
const bounded = useMediaQuery("(min-width: 768px) and (min-height: 30rem)");
const from = computed(() => time.value?.[0]?.toISOString());
const to = computed(() => time.value?.[1]?.toISOString());
const filtered = computed(() => Boolean(tool.value || status.value !== "all" || from.value));
const queryKey = computed(
  () =>
    [
      "mcp-audit",
      serviceId.value,
      page.value,
      tool.value,
      status.value,
      from.value,
      to.value,
    ] as const,
);
const viewportKey = computed(() => JSON.stringify(queryKey.value.slice(1)));
function applyTool() {
  tool.value = toolDraft.value.trim();
}
function clearFilters() {
  toolDraft.value = "";
  tool.value = "";
  status.value = "all";
  time.value = undefined;
  document.getElementById(formId)?.focus();
}
function updateStatus(value: unknown) {
  status.value = value === "SUCCESS" || value === "ERROR" ? value : "all";
}
/** A service-key call names the service itself, so only the credential kind is shown. */
function callerLabel(type?: string, id?: string) {
  const key = `mcpService.audit.principals.${type}`;
  const kind = type && te(key) ? t(key) : type;
  if (type === "SERVICE_KEY") return kind;
  return `${id || "—"} · ${kind ?? "—"}`;
}
function channelLabel(channel?: string) {
  if (!channel) return "—";
  const key = `mcpService.audit.channels.${channel}`;
  return te(key) ? t(key) : channel;
}
watch([tool, status, from, to, serviceId], () => {
  page.value = 1;
  total.value = 0;
});
const { data, isPending, isFetching, isError, error, refetch } = useQuery<
  AuditPage,
  Error,
  AuditPage,
  typeof queryKey.value
>({
  meta: { inlineError: true },
  queryKey,
  queryFn: async ({
    client,
    signal,
    queryKey: [, id, currentPage, name, currentStatus, start, end],
  }) => {
    try {
      return await get<AuditPage>(
        `/v1/mcp-services/${encodeURIComponent(id)}/audit-logs`,
        {
          page: currentPage,
          size: pageSize,
          tool_name: name || undefined,
          status: currentStatus === "all" ? undefined : currentStatus,
          from: start,
          to: end,
        },
        signal,
      );
    } catch (cause) {
      const { status } = normalizeError(cause);
      if (status === 401 || status === 403) {
        client.setQueriesData<AuditPage | null>({ queryKey: ["mcp-audit", id] }, null, {
          updatedAt: 0,
        });
      }
      throw cause;
    }
  },
});
watch(
  [data, isFetching, error],
  ([result, fetching, failure]) => {
    if (failure) {
      const { status, kind } = normalizeError(failure);
      if (!(
        kind === "network" ||
        kind === "timeout" ||
        status === 408 ||
        status === 429 ||
        status >= 500
      )) {
        total.value = 0;
        return;
      }
    }
    if (!result) return;
    total.value = result.total ?? 0;
    if (fetching || failure) return;
    const lastPage = maxCatalogPage(total.value, pageSize);
    if (page.value > lastPage) page.value = lastPage;
  },
  { immediate: true },
);
function retry() {
  panel.value?.focus({ preventScroll: true });
  void refetch();
}
</script>

<template>
  <ListPageShell :fill-available="bounded" class="audit-workspace !p-0">
    <template #heading>
      <PageSection
        :title="t('mcpService.tab.audit')"
        :description="t('mcpService.audit.scopeNote')"
      />
    </template>
    <DataTableShell
      :loading="isFetching && !isPending && !isError"
      :total="total"
      :show-range="!!data && !isError"
      :page="page"
      :page-size="pageSize"
      :page-sizes="[pageSize]"
      :viewport-label="t('mcpService.audit.recordsLabel')"
      :viewport-key="viewportKey"
      catalog
      @page-change="page = $event"
    >
      <template #toolbar>
        <ConsoleToolbar>
          <div class="audit-filters" role="group" :aria-label="t('mcpService.audit.filtersLabel')">
            <div class="audit-tool-filter">
              <label :for="formId" class="audit-filter-label">{{
                t("mcpService.audit.tool")
              }}</label>
              <Input
                :id="formId"
                v-model="toolDraft"
                type="search"
                :placeholder="t('mcpService.audit.toolPlaceholder')"
                @change="applyTool"
                @keydown.enter="applyTool"
              />
            </div>
            <div class="audit-status-filter">
              <span :id="formId + '-status'" class="audit-filter-label">
                {{ t("mcpService.audit.status") }}
              </span>
              <Select :model-value="status" @update:model-value="updateStatus">
                <SelectTrigger :aria-labelledby="formId + '-status'" class="w-full">
                  <SelectValue />
                </SelectTrigger>
                <SelectContent>
                  <SelectItem value="all">{{ t("mcpService.audit.statusAll") }}</SelectItem>
                  <SelectItem value="SUCCESS">{{ t("mcpService.audit.SUCCESS") }}</SelectItem>
                  <SelectItem value="ERROR">{{ t("mcpService.audit.ERROR") }}</SelectItem>
                </SelectContent>
              </Select>
            </div>
            <div class="audit-date-filter">
              <span class="audit-filter-label">{{ t("mcpService.audit.dateRange") }}</span>
              <label class="sr-only" :for="dateStartId">{{ t("mcpService.audit.from") }}</label>
              <label class="sr-only" :for="dateEndId">{{ t("mcpService.audit.to") }}</label>
              <el-date-picker
                :id="[dateStartId, dateEndId]"
                v-model="time"
                class="audit-date-editor"
                type="datetimerange"
                :single-panel="compact"
                range-separator="–"
                :start-placeholder="t('mcpService.audit.from')"
                :end-placeholder="t('mcpService.audit.to')"
              />
            </div>
          </div>
          <template v-if="filtered || toolDraft" #actions>
            <Button class="max-md:min-h-10" variant="ghost" @click="clearFilters">
              {{ t("mcpService.audit.clearFilters") }}
            </Button>
          </template>
        </ConsoleToolbar>
      </template>

      <div ref="panel" tabindex="-1" class="outline-offset-[-2px]">
        <div
          v-if="isPending || (!data && isFetching && !isError)"
          role="status"
          class="grid gap-2 p-3"
        >
          <p class="text-xs text-[var(--ink-secondary)]">{{ t("mcpService.audit.loading") }}</p>
          <Skeleton class="h-16 w-full" aria-hidden="true" />
        </div>
        <CollectionFeedback
          v-else-if="isError"
          kind="error"
          announce
          :title="t('mcpService.audit.loadError')"
          :description="t('mcpService.audit.loadHint')"
        >
          <Button variant="outline" class="max-md:min-h-10" @click="retry">
            {{ t("mcpService.audit.retry") }}
          </Button>
        </CollectionFeedback>
        <CollectionFeedback
          v-else-if="!data?.data?.length"
          :kind="filtered ? 'filtered' : 'empty'"
          :title="t(filtered ? 'mcpService.audit.empty' : 'mcpService.audit.noRecords')"
          :description="
            t(filtered ? 'mcpService.audit.emptyHint' : 'mcpService.audit.noRecordsHint')
          "
        />
        <el-table
          v-else
          :data="data.data"
          :aria-label="t('mcpService.audit.recordsLabel')"
          :scrollbar-tabindex="0"
          scrollbar-always-on
        >
          <el-table-column :label="t('mcpService.audit.time')" min-width="160">
            <template #default="{ row }">{{ formatDateTime(row.created_at) }}</template>
          </el-table-column>
          <el-table-column
            prop="tool_name"
            :label="t('mcpService.audit.tool')"
            min-width="150"
            show-overflow-tooltip
          />
          <el-table-column
            prop="arguments"
            :label="t('mcpService.audit.arguments')"
            min-width="200"
            show-overflow-tooltip
          />
          <el-table-column :label="t('mcpService.audit.channel')" min-width="120">
            <template #default="{ row }">{{ channelLabel(row.channel) }}</template>
          </el-table-column>
          <el-table-column
            :label="t('mcpService.audit.caller')"
            min-width="130"
            show-overflow-tooltip
          >
            <template #default="{ row }">{{
              callerLabel(row.principal_type, row.principal_id)
            }}</template>
          </el-table-column>
          <el-table-column :label="t('mcpService.audit.status')" min-width="110">
            <template #default="{ row }">
              <StatusBadge :tone="row.status === 'SUCCESS' ? 'success' : 'danger'">
                {{ t(`mcpService.audit.${row.status}`) }}
              </StatusBadge>
              <div
                v-if="row.error_code"
                class="mt-1 font-mono text-xs text-[var(--ep-text-color-secondary)]"
              >
                {{ row.error_code }}
              </div>
            </template>
          </el-table-column>
          <el-table-column
            prop="error_message"
            :label="t('mcpService.audit.errorMessage')"
            min-width="200"
            show-overflow-tooltip
          />
          <el-table-column :label="t('mcpService.audit.duration')" prop="duration_ms" width="105" />
          <el-table-column :label="t('mcpService.audit.cache')" prop="cache_level" width="90" />
          <el-table-column
            :label="t('mcpService.audit.guardrail')"
            min-width="130"
            show-overflow-tooltip
          >
            <template #default="{ row }">{{
              row.guardrail_reason || row.guardrail_status
            }}</template>
          </el-table-column>
          <el-table-column label="SQL" width="72">
            <template #default="{ row }">
              <el-button
                v-if="row.generated_sql"
                type="primary"
                link
                @click="selectedSql = row.generated_sql"
                >SQL</el-button
              >
            </template>
          </el-table-column>
        </el-table>
      </div>
    </DataTableShell>
  </ListPageShell>
  <Dialog
    :open="!!selectedSql"
    @update:open="
      (open) => {
        if (!open) selectedSql = undefined;
      }
    "
  >
    <DialogContent :aria-describedby="undefined" class="max-w-[calc(100%-2rem)] sm:max-w-2xl">
      <DialogTitle>SQL</DialogTitle>
      <SqlViewer v-if="selectedSql" :value="selectedSql" label="SQL" />
    </DialogContent>
  </Dialog>
</template>

<style scoped>
.audit-workspace {
  gap: 0;
}

.audit-filters {
  display: flex;
  min-inline-size: 0;
  flex-wrap: wrap;
  align-items: end;
  gap: 8px 12px;
}

.audit-tool-filter,
.audit-status-filter,
.audit-date-filter {
  display: grid;
  min-inline-size: 0;
  gap: 4px;
}

.audit-tool-filter {
  flex: 1 1 10rem;
}

.audit-status-filter {
  flex: 1 1 8rem;
}

.audit-date-filter {
  flex: 2 1 19rem;
}

.audit-filter-label {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  font-weight: 500;
}

.audit-date-filter :deep(.audit-date-editor) {
  inline-size: 100%;
  min-inline-size: 0;
}

.audit-date-filter :deep(.ep-range-input) {
  min-inline-size: 0;
}

@media (width < 768px) {
  .audit-filters {
    display: grid;
    grid-template-columns: minmax(0, 3fr) minmax(0, 2fr);
  }

  .audit-date-filter {
    grid-column: 1 / -1;
  }

  .audit-filters :deep(input[data-slot="input"]),
  .audit-filters :deep([role="combobox"]),
  .audit-date-filter :deep(.audit-date-editor) {
    min-block-size: 40px;
  }
}
</style>
