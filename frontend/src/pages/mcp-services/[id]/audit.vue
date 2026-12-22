<script setup lang="ts">
import { computed, ref, useId, watch } from "vue";
import { createReusableTemplate, useMediaQuery } from "@vueuse/core";
import { useQuery } from "@tanstack/vue-query";
import { useRoute } from "vue-router";
import { useI18n } from "vue-i18n";
import { get, normalizeError } from "~/api/http";
import { maxCatalogPage } from "~/utils/catalog-query";
import type { components } from "~/api/openapi.types";
import { formatDateTime } from "~/composables/datetime";
import type { InfoListItem } from "~/components/common/InfoList.vue";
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
type AuditEvent = components["schemas"]["McpAuditEvent"];
const [DefineDetails, ReuseDetails] = createReusableTemplate<{ row: AuditEvent }>();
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
function statusTone(status?: string) {
  return status === "SUCCESS" ? "success" : "danger";
}
function errorText(row: AuditEvent) {
  return [row.error_code, row.error_message].filter(Boolean).join(" · ");
}
/** Secondary fields of one call, shown in the expanded row (desktop) or its details (mobile). */
function detailItems(row: AuditEvent): InfoListItem[] {
  return [
    {
      key: "caller",
      label: t("mcpService.audit.caller"),
      value: callerLabel(row.principal_type, row.principal_id),
    },
    {
      key: "arguments",
      label: t("mcpService.audit.arguments"),
      value: row.arguments,
      mono: true,
      wrap: true,
    },
    { key: "error", label: t("mcpService.audit.errorMessage"), value: errorText(row), wrap: true },
    { key: "cache", label: t("mcpService.audit.cache"), value: row.cache_level },
    {
      key: "guardrail",
      label: t("mcpService.audit.guardrail"),
      value: row.guardrail_reason || row.guardrail_status,
      wrap: true,
    },
    ...(row.generated_sql ? [{ key: "sql", label: "SQL" }] : []),
  ];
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
  <DefineDetails v-slot="{ row }">
    <InfoList :items="detailItems(row)">
      <template #sql>
        <el-button type="primary" link @click="selectedSql = row.generated_sql">
          {{ t("mcpService.audit.viewSql") }}
        </el-button>
      </template>
    </InfoList>
  </DefineDetails>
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
        <ul v-else-if="compact" class="min-w-0" :aria-label="t('mcpService.audit.recordsLabel')">
          <li v-for="row in data.data" :key="row.id" class="audit-mobile-row">
            <div class="flex min-w-0 items-center gap-2">
              <StatusBadge :tone="statusTone(row.status)">
                {{ t(`mcpService.audit.${row.status}`) }}
              </StatusBadge>
              <span class="min-w-0 truncate font-semibold">{{ row.tool_name }}</span>
            </div>
            <div class="audit-mobile-meta">
              <span>{{ formatDateTime(row.created_at ?? "", "—") }}</span>
              <span>{{ channelLabel(row.channel) }}</span>
              <span class="tabular-nums">{{ row.duration_ms }} ms</span>
            </div>
            <p v-if="errorText(row)" class="audit-mobile-error">{{ errorText(row) }}</p>
            <details class="audit-mobile-details">
              <summary>
                {{ t("common.detail") }}
                <span class="sr-only"
                  >{{ row.tool_name }} {{ formatDateTime(row.created_at ?? "", "—") }}</span
                >
              </summary>
              <ReuseDetails :row="row" />
            </details>
          </li>
        </ul>
        <el-table
          v-else
          :data="data.data"
          row-key="id"
          :aria-label="t('mcpService.audit.recordsLabel')"
          :scrollbar-tabindex="0"
          scrollbar-always-on
        >
          <el-table-column type="expand" width="40">
            <template #header>
              <span class="sr-only">{{ t("common.detail") }}</span>
            </template>
            <template #default="{ row }">
              <div class="audit-row-details"><ReuseDetails :row="row" /></div>
            </template>
          </el-table-column>
          <el-table-column :label="t('mcpService.audit.time')" width="160">
            <template #default="{ row }">{{ formatDateTime(row.created_at) }}</template>
          </el-table-column>
          <el-table-column
            prop="tool_name"
            :label="t('mcpService.audit.tool')"
            min-width="150"
            show-overflow-tooltip
          />
          <el-table-column
            :label="t('mcpService.audit.channel')"
            min-width="140"
            show-overflow-tooltip
          >
            <template #default="{ row }">{{ channelLabel(row.channel) }}</template>
          </el-table-column>
          <el-table-column :label="t('mcpService.audit.status')" width="90">
            <template #default="{ row }">
              <StatusBadge :tone="statusTone(row.status)">
                {{ t(`mcpService.audit.${row.status}`) }}
              </StatusBadge>
            </template>
          </el-table-column>
          <el-table-column
            :label="t('mcpService.audit.errorMessage')"
            min-width="180"
            show-overflow-tooltip
          >
            <template #default="{ row }">{{ errorText(row) }}</template>
          </el-table-column>
          <el-table-column
            :label="t('mcpService.audit.duration')"
            prop="duration_ms"
            width="110"
            align="right"
          />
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
  font-weight: 600;
}

.audit-date-filter :deep(.audit-date-editor) {
  inline-size: 100%;
  min-inline-size: 0;
}

.audit-date-filter :deep(.ep-range-input) {
  min-inline-size: 0;
}

.audit-row-details {
  margin: 4px 12px 8px 44px;
  padding: 12px 16px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
}

.audit-mobile-row {
  display: grid;
  min-inline-size: 0;
  gap: 6px;
  padding: 12px;
}

.audit-mobile-row + .audit-mobile-row {
  border-block-start: 1px solid var(--stroke-default);
}

.audit-mobile-meta {
  display: flex;
  min-inline-size: 0;
  flex-wrap: wrap;
  gap: 4px 12px;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}

.audit-mobile-error {
  margin: 0;
  padding: 6px 10px;
  border: 1px solid var(--ep-color-danger-light-8);
  border-radius: var(--radius-control);
  background: var(--ep-color-danger-light-9);
  overflow-wrap: anywhere;
  color: var(--status-danger);
  font-size: var(--font-size-support);
}

.audit-mobile-details > summary {
  display: flex;
  min-block-size: 40px;
  align-items: center;
  color: var(--brand-link);
  cursor: pointer;
}

.audit-mobile-details > summary:focus-visible {
  border-radius: var(--radius-control);
  outline: 2px solid var(--focus-ring);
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
