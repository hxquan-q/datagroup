<script setup lang="ts">
import { Empty, EmptyHeader, EmptyDescription } from "~/components/ui/empty";
import { computed, defineAsyncComponent, ref, watch } from "vue";
import type { DefaultLabelFormatterCallbackParams } from "echarts";
import type { EChartsCoreOption } from "echarts/core";
import { useI18n } from "vue-i18n";
import { useMediaQuery } from "@vueuse/core";
import { keepPreviousData, useQuery } from "@tanstack/vue-query";
import { LoaderCircle, RefreshCw, TriangleAlert } from "@lucide/vue";
import type { McpInvocationLogVO } from "~/api/mcp-usage";
import { listMcpInvocationLogs, queryMcpUsageStats } from "~/api/mcp-usage";
import { replayInvocationLog, type McpReplayResultVO } from "~/api/mcp-service";
import { normalizeError, resolveErrorMessage } from "~/api/error";
import { notifyError } from "~/api/http";
import { mcpUsageKeys } from "~/api/query-keys";
import BaseChart from "~/components/common/BaseChart.vue";
import DataTableShell from "~/components/common/DataTableShell.vue";
import DataTableSkeleton from "~/components/common/DataTableSkeleton.vue";
import { Button } from "~/components/ui/button";
import { Input } from "~/components/ui/input";
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "~/components/ui/select";
import {
  Sheet,
  SheetContent,
  SheetDescription,
  SheetHeader,
  SheetTitle,
} from "~/components/ui/sheet";
import { Tooltip, TooltipContent, TooltipProvider, TooltipTrigger } from "~/components/ui/tooltip";
import { Skeleton } from "~/components/ui/skeleton";
import type { InfoListItem } from "~/components/common/InfoList.vue";
import type { StatusTone } from "~/components/common/StatusBadge.vue";
import { formatDateTime } from "~/composables/datetime";
import { useChartSeriesColors } from "~/components/chart/xiaoaiEchartsTheme";
import { escapeHtml } from "~/utils/html";
import { fillDailyTrendGaps } from "~/utils/usage-stats";

const SqlViewer = defineAsyncComponent(() => import("~/components/common/editors/SqlViewer.vue"));

const { t } = useI18n();
const props = defineProps<{ serviceId: string }>();

const statsNote = ref<HTMLElement>();
const logsPanel = ref<HTMLElement>();
const selectedLog = ref<McpInvocationLogVO | null>(null);
const logDetailVisible = ref(false);
const replaying = ref(false);
const replayResult = ref<McpReplayResultVO | null>(null);
let logOpener: HTMLElement | null = null;
const chartColors = useChartSeriesColors();
const reducedMotion = useMediaQuery("(prefers-reduced-motion: reduce)");

const page = ref(1);
const size = ref(10);
const toolFilter = ref("");
const appliedToolFilter = ref("");
const statusFilter = ref<"all" | "true" | "false">("all");
const successFilter = computed<boolean | null>(() =>
  statusFilter.value === "all" ? null : statusFilter.value === "true",
);

const statsQueryKey = computed(() => mcpUsageKeys.stats(props.serviceId, 15));
const {
  data: stats,
  isPending: statsPending,
  error: statsError,
  isFetching: statsLoading,
  refetch: refetchStats,
} = useQuery({
  queryKey: statsQueryKey,
  queryFn: queryMcpUsageStats,
  meta: { inlineError: true },
});

const readFailure = computed(() => (statsError.value ? normalizeError(statsError.value) : null));
function retryStats() {
  statsNote.value?.focus({ preventScroll: true });
  void refetchStats();
}

const logsQueryKey = computed(() =>
  mcpUsageKeys.logs(
    props.serviceId,
    page.value,
    size.value,
    appliedToolFilter.value,
    successFilter.value,
  ),
);
const {
  data: logsPage,
  isPending: logsPending,
  isFetching: logsLoading,
  isError: logsError,
  refetch: refetchLogs,
} = useQuery({
  queryKey: logsQueryKey,
  queryFn: ({ signal, queryKey: [, , serviceId, request] }) =>
    listMcpInvocationLogs(
      serviceId,
      request.page,
      request.size,
      request.toolName || undefined,
      request.success ?? undefined,
      signal,
    ),
  placeholderData: (previous, previousQuery) => {
    const previousRequest = previousQuery?.queryKey[3];
    return previousQuery?.queryKey[2] === props.serviceId &&
      previousRequest?.toolName === appliedToolFilter.value &&
      previousRequest?.success === successFilter.value &&
      previousRequest?.size === size.value
      ? keepPreviousData(previous)
      : undefined;
  },
  meta: { inlineError: true },
  staleTime: 0,
});

const logs = computed(() => logsPage.value?.data || []);
const totalLogs = computed(() => logsPage.value?.total ?? 0);

const successRateHealth = computed<{ tone: StatusTone; label: string } | null>(() => {
  const rate = stats.value?.success_rate;
  if (rate == null || !stats.value?.total_calls) return null;
  if (rate >= 95) return { tone: "success", label: t("mcpService.stats.rateHealthy") };
  if (rate >= 90) return { tone: "warning", label: t("mcpService.stats.rateDegraded") };
  return { tone: "danger", label: t("mcpService.stats.rateCritical") };
});

const executionItems = computed<InfoListItem[]>(() => {
  const log = selectedLog.value;
  if (!log) return [];
  return [
    { key: "method", label: t("mcpService.stats.method"), value: log.method, mono: true },
    { key: "duration", label: t("mcpService.stats.duration"), value: `${log.duration_ms} ms` },
    { key: "time", label: t("mcpService.stats.time"), value: formatDateTime(log.created_at) },
    {
      key: "caller",
      label: t("mcpService.stats.caller"),
      value: log.caller_name || log.caller_id || t("mcpService.stats.unknownCaller"),
    },
    { key: "clientIp", label: t("mcpService.stats.clientIp"), value: log.client_ip, mono: true },
    { key: "clientApp", label: t("mcpService.stats.clientApp"), value: log.client_app, wrap: true },
    { key: "clientVersion", label: t("mcpService.stats.clientVersion"), value: log.client_version },
    { key: "statDate", label: t("mcpService.stats.statDate"), value: log.stat_date },
    { key: "logId", label: t("mcpService.stats.logId"), value: log.id, mono: true, copyable: true },
  ];
});

const evidenceItems = computed<InfoListItem[]>(() => {
  const log = selectedLog.value;
  if (!log) return [];
  const items: InfoListItem[] = [];
  if (log.metric_code) {
    items.push({
      key: "metric",
      label: t("mcpService.stats.hitMetric"),
      value: log.metric_code,
      mono: true,
    });
  }
  if (log.row_count != null) {
    items.push({ key: "rowCount", label: t("mcpService.stats.rowCount"), value: log.row_count });
  }
  return items;
});

const replayItems = computed<InfoListItem[]>(() => {
  const result = replayResult.value;
  if (!result) return [];
  const items: InfoListItem[] = [
    { key: "replayStatus", label: t("mcpService.stats.replaySuccess") },
  ];
  if (result.replay_row_count != null) {
    items.push({ key: "replayRows", label: t("mcpService.stats.rowCount") });
  }
  if (result.sql_changed) {
    items.push({ key: "sqlDrift", label: t("mcpService.stats.sqlDrift") });
  }
  return items;
});

type AxisItem = DefaultLabelFormatterCallbackParams & { axisValue?: string };

const trendOption = computed<EChartsCoreOption>(() => {
  const colors = chartColors.value;
  const trend = fillDailyTrendGaps(stats.value?.daily_trend || []);
  const successRateLabel = t("mcpService.stats.successRate");

  return {
    animation: !reducedMotion.value,
    animationDuration: 300,
    grid: { left: 8, right: 12, top: 38, bottom: 4, containLabel: true },
    legend: {
      top: 0,
      right: 0,
      itemWidth: 10,
      itemHeight: 10,
    },
    tooltip: {
      trigger: "axis",
      axisPointer: { type: "shadow" },
      formatter: (params: AxisItem | AxisItem[]) => {
        const items = Array.isArray(params) ? params : [params];
        const lines = items.map((item) => {
          const value = item.value == null ? "-" : String(item.value);
          return `${item.marker}${escapeHtml(String(item.seriesName ?? ""))}: ${value}`;
        });
        const day = trend[items[0]?.dataIndex];
        if (day) {
          const rate =
            day.total_calls > 0 && day.success_rate != null ? `${day.success_rate}%` : "—";
          lines.push(`${escapeHtml(successRateLabel)}: ${rate}`);
        }
        return [escapeHtml(items[0]?.axisValue || ""), ...lines].join("<br/>");
      },
    },
    xAxis: {
      type: "category",
      data: trend.map((item) => item.date),
      axisLabel: {
        formatter: (value: string) => value.slice(5),
      },
    },
    yAxis: {
      type: "value",
      minInterval: 1,
    },
    series: [
      {
        name: t("mcpService.stats.successCount"),
        type: "bar",
        stack: "calls",
        barMaxWidth: 18,
        data: trend.map((item) => item.success_calls),
        itemStyle: { color: colors.success },
      },
      {
        name: t("mcpService.stats.failedCount"),
        type: "bar",
        stack: "calls",
        barMaxWidth: 18,
        data: trend.map((item) => item.failed_calls),
        itemStyle: { color: colors.danger, borderRadius: [3, 3, 0, 0] },
      },
    ],
  };
});

const topTools = computed(() =>
  [...(stats.value?.tool_distribution || [])]
    .sort((a, b) => b.call_count - a.call_count)
    .slice(0, 8)
    .reverse(),
);

const toolDistributionOption = computed<EChartsCoreOption>(() => {
  const tools = topTools.value;
  const colors = chartColors.value;

  return {
    animation: !reducedMotion.value,
    animationDuration: 300,
    grid: { left: 8, right: 44, top: 10, bottom: 4, containLabel: true },
    tooltip: {
      trigger: "axis",
      axisPointer: { type: "shadow" },
      formatter: (params: AxisItem | AxisItem[]) => {
        const item = Array.isArray(params) ? params[0] : params;
        const tool = tools[item?.dataIndex];
        if (!tool) return "";
        return [
          `<strong>${escapeHtml(tool.tool_name)}</strong>`,
          `${t("mcpService.stats.callCount")}: ${tool.call_count}`,
          `${t("mcpService.stats.successRate")}: ${tool.success_rate}%`,
        ].join("<br/>");
      },
    },
    xAxis: {
      type: "value",
      minInterval: 1,
    },
    yAxis: {
      type: "category",
      data: tools.map((tool) => tool.tool_name),
      axisLabel: {
        width: 140,
        overflow: "truncate",
      },
      axisLine: { show: false },
    },
    series: [
      {
        name: t("mcpService.stats.callCount"),
        type: "bar",
        data: tools.map((tool) => tool.call_count),
        barMaxWidth: 16,
        label: {
          show: true,
          position: "right",
          color: colors.label,
          textBorderWidth: 0,
          formatter: ({ dataIndex }: DefaultLabelFormatterCallbackParams) =>
            `${tools[dataIndex]?.percentage ?? 0}%`,
        },
        itemStyle: { borderRadius: [0, 4, 4, 0] },
      },
    ],
  };
});

const applyToolFilter = () => {
  const isSameQuery = appliedToolFilter.value === toolFilter.value.trim() && page.value === 1;
  appliedToolFilter.value = toolFilter.value.trim();
  page.value = 1;
  return isSameQuery;
};

const handleRefresh = async () => {
  const needsManualRefetch = applyToolFilter();
  await Promise.all([refetchStats(), needsManualRefetch ? refetchLogs() : Promise.resolve()]);
};

function updateLogsStatus(value: unknown) {
  statusFilter.value = value === "true" || value === "false" ? value : "all";
  applyToolFilter();
}

function retryLogs() {
  logsPanel.value?.focus({ preventScroll: true });
  void refetchLogs();
}

const handleFilterChange = () => {
  if (applyToolFilter()) {
    void refetchLogs();
  }
};

const handlePageChange = (newPage: number) => {
  page.value = newPage;
};

const handleSizeChange = (newSize: number) => {
  size.value = newSize;
  page.value = 1;
};

const openLogDetail = (log: McpInvocationLogVO) => {
  const active = document.activeElement;
  logOpener = active instanceof HTMLElement && logsPanel.value?.contains(active) ? active : null;
  replayResult.value = null;
  selectedLog.value = log;
  logDetailVisible.value = true;
};

const handleReplay = async () => {
  if (!selectedLog.value || replaying.value) return;
  replaying.value = true;
  try {
    replayResult.value = await replayInvocationLog(props.serviceId, selectedLog.value.id);
  } catch (error) {
    replayResult.value = null;
    notifyError(error, t("mcpService.stats.replayFailed"));
  } finally {
    replaying.value = false;
  }
};

watch(
  () => props.serviceId,
  () => {
    page.value = 1;
  },
);
</script>

<template>
  <div class="flex flex-col gap-6">
    <p ref="statsNote" tabindex="-1" class="text-xs text-[var(--ep-text-color-secondary)]">
      {{ t("mcpService.stats.scopeNote") }}
    </p>
    <WorkspaceColumns
      v-if="statsPending"
      role="status"
      aria-busy="true"
      :aria-label="t('common.loading')"
      :columns="['repeat(4, minmax(0, 1fr))']"
      :stacked="['repeat(2, minmax(0, 1fr))']"
      :collapse="900"
      gap="16"
    >
      <span class="sr-only">{{ t("mcpService.directory.loadingUsage") }}</span>
      <Skeleton v-for="n in 4" :key="n" class="h-24" />
    </WorkspaceColumns>
    <div v-if="readFailure" role="status" class="flex flex-wrap items-center gap-3 text-sm">
      <span
        ><span>{{
          stats ? t("mcpService.stats.staleStats") : t("mcpService.stats.statsLoadError")
        }}</span>
        {{ resolveErrorMessage(readFailure, t("common.loadFailed")) }}</span
      >
      <Button
        type="button"
        variant="outline"
        size="sm"
        class="max-md:min-h-11"
        :disabled="statsLoading"
        @click="retryStats"
      >
        {{ t("mcpService.stats.retryStats") }}
      </Button>
    </div>
    <WorkspaceColumns
      v-if="stats"
      :columns="['repeat(4, minmax(0, 1fr))']"
      :stacked="['repeat(2, minmax(0, 1fr))']"
      :collapse="900"
      gap="16"
    >
      <WorkSurface density="compact" class="stats-kpi-card">
        <div class="metric-label">{{ t("mcpService.stats.totalCalls") }}</div>
        <div class="metric-value font-semibold">
          {{ stats.total_calls }}
          <span class="metric-unit">{{ t("mcpService.stats.times") }}</span>
        </div>
      </WorkSurface>

      <WorkSurface density="compact" class="stats-kpi-card">
        <div class="metric-label">{{ t("mcpService.stats.todayCalls") }}</div>
        <div class="metric-value font-semibold">
          {{ stats.today_calls }}
          <span class="metric-unit">{{ t("mcpService.stats.times") }}</span>
        </div>
      </WorkSurface>

      <WorkSurface density="compact" class="stats-kpi-card">
        <div class="flex items-center justify-between gap-2">
          <span class="metric-label">{{ t("mcpService.stats.successRate") }}</span>
          <StatusBadge v-if="successRateHealth" :tone="successRateHealth.tone">
            {{ successRateHealth.label }}
          </StatusBadge>
        </div>
        <div class="metric-value font-semibold">
          {{ stats.total_calls > 0 ? `${stats.success_rate}%` : "—" }}
        </div>
      </WorkSurface>

      <WorkSurface density="compact" class="stats-kpi-card">
        <div class="metric-label">{{ t("mcpService.stats.avgDuration") }}</div>
        <div class="metric-value font-semibold">
          {{ stats.avg_duration_ms }}
          <span class="metric-unit">{{ t("mcpService.stats.ms") }}</span>
        </div>
      </WorkSurface>
    </WorkspaceColumns>

    <WorkspaceColumns
      v-if="stats"
      :columns="['repeat(2, minmax(0, 1fr))']"
      :collapse="900"
      gap="16"
    >
      <!-- 15-Day Trend -->
      <WorkSurface density="compact" :level="3" :title="t('mcpService.stats.trendTitle')">
        <div v-if="!stats?.daily_trend?.length" class="py-6">
          <Empty
            ><EmptyHeader
              ><EmptyDescription>{{
                t("mcpService.stats.emptyStats")
              }}</EmptyDescription></EmptyHeader
            ></Empty
          >
        </div>
        <BaseChart v-else :option="trendOption" variant="bar" height="280px" />
      </WorkSurface>

      <!-- Tool Distribution -->
      <WorkSurface
        density="compact"
        :level="3"
        :title="t('mcpService.stats.toolDistributionTitle')"
      >
        <div v-if="!stats?.tool_distribution?.length" class="py-6">
          <Empty
            ><EmptyHeader
              ><EmptyDescription>{{
                t("mcpService.stats.emptyStats")
              }}</EmptyDescription></EmptyHeader
            ></Empty
          >
        </div>
        <BaseChart v-else :option="toolDistributionOption" variant="bar" height="280px" />
        <details v-if="stats?.tool_distribution?.length" class="chart-data-details">
          <summary>{{ t("mcpService.stats.chartData") }}</summary>
          <table>
            <thead>
              <tr>
                <th>{{ t("mcpService.stats.toolName") }}</th>
                <th>{{ t("mcpService.stats.callCount") }}</th>
                <th>{{ t("mcpService.stats.successRate") }}</th>
                <th>{{ t("mcpService.stats.share") }}</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="tool in topTools" :key="tool.tool_name">
                <td><ListCellText :value="tool.tool_name" mono /></td>
                <td>{{ tool.call_count }}</td>
                <td>{{ tool.success_rate }}%</td>
                <td>{{ tool.percentage }}%</td>
              </tr>
            </tbody>
          </table>
        </details>
      </WorkSurface>
    </WorkspaceColumns>
    <!-- Bottom Section: Invocation Logs Table -->
    <PageSection
      :title="t('mcpService.stats.logsTitle')"
      :description="t('mcpService.stats.logsSubtitle')"
    >
      <DataTableShell
        catalog
        fixed-body
        class="logs-table-shell"
        :loading="logsLoading && !logsPending && !logsError"
        :total="logsError ? 0 : totalLogs"
        :page="page"
        :page-size="size"
        :page-sizes="[10, 20, 50]"
        @page-change="handlePageChange"
        @page-size-change="handleSizeChange"
      >
        <template #toolbar>
          <div class="flex min-w-0 flex-wrap items-center gap-2">
            <Input
              v-model="toolFilter"
              type="search"
              class="min-w-0 flex-[1_1_10rem] max-md:min-h-10"
              :aria-label="t('mcpService.stats.toolFilterPlaceholder')"
              :placeholder="t('mcpService.stats.toolFilterPlaceholder')"
              @keyup.enter="handleFilterChange"
              @change="handleFilterChange"
            />
            <Select :model-value="statusFilter" @update:model-value="updateLogsStatus">
              <SelectTrigger
                :aria-label="t('mcpService.stats.status')"
                class="w-auto max-md:min-h-10"
              >
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                <SelectItem value="all">{{ t("mcpService.stats.statusAll") }}</SelectItem>
                <SelectItem value="true">{{ t("mcpService.stats.statusSuccess") }}</SelectItem>
                <SelectItem value="false">{{ t("mcpService.stats.statusFailed") }}</SelectItem>
              </SelectContent>
            </Select>
          </div>
        </template>
        <template #toolbarActions>
          <Button variant="outline" class="max-md:min-h-10" @click="handleRefresh">
            <RefreshCw :size="15" :stroke-width="1.75" aria-hidden="true" />
            {{ t("mcpService.stats.refresh") }}
          </Button>
        </template>
        <div ref="logsPanel" tabindex="-1" class="min-w-0 outline-offset-[-2px]">
          <DataTableSkeleton v-if="logsPending" :label="t('mcpService.stats.logsLoading')" />
          <CollectionFeedback
            v-else-if="logsError"
            kind="error"
            announce
            :title="t('mcpService.stats.logLoadError')"
            :description="t('mcpService.stats.logLoadHint')"
          >
            <Button variant="outline" class="max-md:min-h-10" @click="retryLogs">
              {{ t("mcpService.stats.retryLogs") }}
            </Button>
          </CollectionFeedback>
          <CollectionFeedback
            v-else-if="!logs.length"
            :kind="appliedToolFilter || successFilter !== null ? 'filtered' : 'empty'"
            :title="t('mcpService.stats.emptyLogs')"
            :description="
              t(
                appliedToolFilter || successFilter !== null
                  ? 'mcpService.stats.logsFilterHint'
                  : 'mcpService.stats.logsEmptyHint',
              )
            "
          />
          <el-table
            v-else
            :data="logs"
            class="console-responsive-table console-list-table w-full log-table"
            row-key="id"
            :scrollbar-tabindex="0"
            @row-click="openLogDetail"
          >
            <el-table-column :label="t('mcpService.stats.time')" min-width="170">
              <template #default="{ row }">
                <span
                  class="font-mono text-xs whitespace-nowrap text-[var(--ep-text-color-regular)]"
                >
                  {{ formatDateTime(row.created_at) }}
                </span>
              </template>
            </el-table-column>

            <el-table-column :label="t('mcpService.stats.toolName')" min-width="150">
              <template #default="{ row }">
                <span
                  class="font-mono text-xs font-medium whitespace-nowrap text-[var(--ep-text-color-primary)]"
                >
                  {{ row.tool_name || "-" }}
                </span>
              </template>
            </el-table-column>

            <el-table-column :label="t('mcpService.stats.caller')" min-width="130">
              <template #default="{ row }">
                <span class="text-xs text-[var(--ep-text-color-regular)]">
                  {{ row.caller_name || row.caller_id || t("mcpService.stats.unknownCaller") }}
                </span>
              </template>
            </el-table-column>

            <el-table-column :label="t('mcpService.stats.clientIp')" min-width="130">
              <template #default="{ row }">
                <span class="font-mono text-xs text-[var(--ep-text-color-secondary)]">
                  {{ row.client_ip || "-" }}
                </span>
              </template>
            </el-table-column>

            <el-table-column :label="t('mcpService.stats.clientApp')" min-width="130">
              <template #default="{ row }">
                <span class="text-xs text-[var(--ep-text-color-secondary)]">
                  {{ row.client_app || "-" }}
                </span>
              </template>
            </el-table-column>

            <el-table-column :label="t('mcpService.stats.clientVersion')" min-width="100">
              <template #default="{ row }">
                <span class="font-mono text-xs text-[var(--ep-text-color-secondary)]">
                  {{ row.client_version || "-" }}
                </span>
              </template>
            </el-table-column>

            <el-table-column :label="t('mcpService.stats.duration')" min-width="110">
              <template #default="{ row }">
                <span class="font-mono text-xs text-[var(--ep-text-color-regular)]">
                  {{ row.duration_ms }} ms
                </span>
              </template>
            </el-table-column>

            <el-table-column :label="t('mcpService.stats.status')" width="100" align="center">
              <template #default="{ row }">
                <StatusBadge :tone="row.success ? 'success' : 'danger'">
                  {{
                    row.success
                      ? t("mcpService.stats.statusSuccess")
                      : t("mcpService.stats.statusFailed")
                  }}
                </StatusBadge>
              </template>
            </el-table-column>

            <el-table-column :label="t('mcpService.stats.errorMessage')" min-width="180">
              <template #default="{ row }">
                <div v-if="row.error_message" class="flex items-center gap-1.5">
                  <span class="text-xs text-[var(--ep-color-danger)] truncate max-w-[220px]">
                    {{ row.error_message }}
                  </span>
                  <TooltipProvider>
                    <Tooltip>
                      <TooltipTrigger as-child>
                        <Button
                          type="button"
                          variant="ghost"
                          size="icon-sm"
                          class="text-destructive"
                          :aria-label="t('mcpService.stats.errorMessage')"
                          @click.stop
                        >
                          <TriangleAlert :stroke-width="1.75" aria-hidden="true" />
                        </Button>
                      </TooltipTrigger>
                      <TooltipContent
                        side="top"
                        align="start"
                        class="max-w-[min(350px,90vw)] whitespace-pre-wrap [overflow-wrap:anywhere]"
                      >
                        <strong class="block">{{ t("mcpService.stats.errorMessage") }}</strong>
                        {{ row.error_message }}
                      </TooltipContent>
                    </Tooltip>
                  </TooltipProvider>
                </div>
                <span v-else class="text-xs text-[var(--ep-text-color-placeholder)]">-</span>
              </template>
            </el-table-column>

            <!-- @vue-generic {McpInvocationLogVO} -->
            <el-table-column
              class-name="console-action-column"
              fixed="right"
              :label="t('common.actions')"
              width="90"
              align="right"
            >
              <template #default="{ row }">
                <div class="table-actions">
                  <Button type="button" variant="link" @click.stop="openLogDetail(row)">
                    {{ t("common.detail") }}
                  </Button>
                </div>
              </template>
            </el-table-column>
          </el-table>
        </div>
      </DataTableShell>
    </PageSection>

    <Sheet v-model:open="logDetailVisible">
      <SheetContent
        v-if="selectedLog"
        class="w-[min(440px,100vw)]"
        @close-auto-focus.prevent="(logOpener?.isConnected ? logOpener : logsPanel)?.focus()"
      >
        <SheetHeader>
          <SheetTitle>{{ t("mcpService.stats.logDetailTitle") }}</SheetTitle>
          <SheetDescription class="font-mono break-all">
            {{ selectedLog.tool_name || selectedLog.method }}
          </SheetDescription>
          <div class="flex flex-wrap items-center gap-2">
            <StatusBadge :tone="selectedLog.success ? 'success' : 'danger'">
              {{
                selectedLog.success
                  ? t("mcpService.stats.statusSuccess")
                  : t("mcpService.stats.statusFailed")
              }}
            </StatusBadge>
            <Button
              v-if="selectedLog.method === 'tools/call' && selectedLog.request_params"
              type="button"
              size="sm"
              :disabled="replaying"
              :aria-busy="replaying"
              @click="handleReplay"
            >
              <LoaderCircle
                v-if="replaying"
                class="animate-spin motion-reduce:animate-none"
                aria-hidden="true"
              />
              {{ t("mcpService.stats.replay") }}
            </Button>
          </div>
        </SheetHeader>
        <div class="min-h-0 flex-1 overflow-auto px-6 pb-6">
          <PageSection :title="t('mcpService.stats.executionInfo')">
            <InfoList :items="executionItems" />
          </PageSection>

          <PageSection v-if="evidenceItems.length" :title="t('mcpService.stats.evidence')">
            <InfoList :items="evidenceItems" />
          </PageSection>

          <PageSection v-if="selectedLog.executed_sql" :title="t('mcpService.stats.executedSql')">
            <SqlViewer
              :value="selectedLog.executed_sql"
              :label="t('mcpService.stats.executedSql')"
            />
          </PageSection>

          <PageSection
            v-if="selectedLog.request_params"
            :title="t('mcpService.stats.requestParams')"
          >
            <pre class="detail-pre">{{ selectedLog.request_params }}</pre>
          </PageSection>

          <PageSection v-if="selectedLog.error_message" :title="t('mcpService.stats.errorMessage')">
            <pre class="detail-pre text-[var(--ep-color-danger)]">{{
              selectedLog.error_message
            }}</pre>
          </PageSection>

          <PageSection v-if="replayResult" :title="t('mcpService.stats.replayResult')">
            <InfoList :items="replayItems">
              <template #replayStatus>
                <StatusBadge :tone="replayResult.replay_success ? 'success' : 'danger'">
                  {{
                    replayResult.replay_success
                      ? t("mcpService.stats.statusSuccess")
                      : t("mcpService.stats.statusFailed")
                  }}
                </StatusBadge>
              </template>
              <template #replayRows>
                <span>{{ replayResult.replay_row_count }}</span>
                <StatusBadge :tone="replayResult.row_count_match ? 'success' : 'warning'">
                  {{
                    replayResult.row_count_match
                      ? t("mcpService.stats.rowsMatch")
                      : t("mcpService.stats.rowsDiffer")
                  }}
                </StatusBadge>
              </template>
              <template #sqlDrift>
                <StatusBadge tone="warning">{{ t("mcpService.stats.sqlChanged") }}</StatusBadge>
              </template>
            </InfoList>
          </PageSection>
        </div>
      </SheetContent>
    </Sheet>
  </div>
</template>

<style scoped>
.chart-data-details {
  margin-top: 8px;
  font-size: var(--font-size-support);
  color: var(--ep-text-color-secondary);
}

.chart-data-details summary {
  cursor: pointer;
  color: var(--brand-link);
  outline-offset: 2px;
}

.chart-data-details table {
  width: 100%;
  margin-top: 8px;
  border-collapse: collapse;
}

.chart-data-details th,
.chart-data-details td {
  padding: 6px 8px;
  border-top: 1px solid var(--ep-border-color-lighter);
  text-align: left;
}

.chart-data-details th {
  color: var(--ep-text-color-primary);
  font-weight: 600;
}

.stats-kpi-card {
  transition:
    border-color var(--xiaoai-motion),
    box-shadow var(--xiaoai-motion);
}

.stats-kpi-card:hover {
  border-color: var(--selection-border);
  box-shadow: var(--shadow-card-hover);
}

.metric-label {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  font-weight: 600;
}

.metric-value {
  display: flex;
  margin-top: 6px;
  align-items: baseline;
  gap: 4px;
  color: var(--ink-heading);
  font-size: var(--font-size-page);
  font-variant-numeric: tabular-nums;
  letter-spacing: -0.02em;
  line-height: 1.25;
}

.metric-unit {
  font-size: var(--font-size-support);
  font-weight: normal;
  color: var(--ep-text-color-secondary);
}

.log-table :deep(tbody tr) {
  cursor: pointer;
}

@media (width >= 768px) and (height >= 30rem) {
  .logs-table-shell {
    block-size: clamp(320px, 52dvh, 540px);
  }
}

.detail-pre {
  margin: 0;
  padding: 10px 12px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
  color: var(--ink-primary);
  font-family: var(--font-mono);
  font-size: var(--font-size-support);
  line-height: 1.6;
  white-space: pre-wrap;
  word-break: break-word;
}
</style>
