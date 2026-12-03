<script setup lang="ts">
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import { useQueries } from "@tanstack/vue-query";
import { ArrowUpRight, Server } from "@lucide/vue";
import type { McpServiceVO } from "~/api/mcp-service";
import { getMcpUsageStats, type McpUsageStatsVO } from "~/api/mcp-usage";
import { mcpUsageKeys } from "~/api/query-keys";
import SparklineChart from "~/components/common/SparklineChart.vue";
import type { StatusTone } from "~/components/common/StatusBadge.vue";
import { toTrendSparkPoints } from "~/utils/usage-stats";

const props = defineProps<{
  services: McpServiceVO[];
  hasFilter?: boolean;
}>();

const emit = defineEmits<{
  detail: [service: McpServiceVO];
}>();

const { t } = useI18n();

const TREND_DAYS = 15;

const statsQueries = useQueries({
  queries: () =>
    props.services.map((service) => ({
      queryKey: mcpUsageKeys.stats(service.id, TREND_DAYS),
      queryFn: ({ signal }: { signal: AbortSignal }) =>
        getMcpUsageStats(service.id, TREND_DAYS, signal),
      staleTime: 60_000,
    })),
});

function statsOf(index: number): McpUsageStatsVO | null {
  return statsQueries.value[index]?.data ?? null;
}

function isStatsPending(index: number): boolean {
  return statsQueries.value[index]?.isPending ?? false;
}

function trendPoints(index: number) {
  return toTrendSparkPoints(statsOf(index), TREND_DAYS);
}

function trendColor(index: number): string {
  return ["var(--chart-blue)", "var(--chart-green)", "var(--chart-amber)"][index % 3];
}

function statusLabel(status: string): string {
  switch (status) {
    case "DRAFT":
      return t("mcpService.status.draft");
    case "PUBLISHED":
      return t("mcpService.status.published");
    case "DISABLED":
      return t("mcpService.status.disabled");
    default:
      return status;
  }
}

function statusTone(status: string): StatusTone {
  if (status === "PUBLISHED") return "success";
  if (status === "DISABLED") return "warning";
  return "neutral";
}

function endpointText(service: McpServiceVO): string {
  return service.endpoint_path || service.description || service.code;
}

const emptyDescription = computed(() =>
  props.hasFilter ? t("mcpService.emptySearchResult") : t("mcpService.emptyList"),
);
</script>

<template>
  <div v-if="services.length === 0" class="card-empty">
    <el-empty :description="emptyDescription" />
  </div>
  <div v-else class="service-card-grid">
    <article
      v-for="(service, index) in services"
      :key="service.id"
      class="service-card"
      role="button"
      tabindex="0"
      @click="emit('detail', service)"
      @keydown.enter="emit('detail', service)"
      @keydown.space.prevent="emit('detail', service)"
    >
      <div class="card-topline">
        <span class="card-icon"><Server :size="20" /></span>
        <span class="card-arrow" aria-hidden="true"><ArrowUpRight :size="17" /></span>
      </div>

      <div class="card-stat-row">
        <div class="card-count-block" :title="t('mcpService.stats.scopeNote')">
          <div class="card-count">
            <span v-if="isStatsPending(index)" class="count-skeleton"></span>
            <template v-else>{{ statsOf(index)?.total_calls ?? 0 }}</template>
          </div>
          <div class="card-count-label">{{ t("mcpService.cardCallsLabel") }}</div>
        </div>
        <div v-if="!isStatsPending(index) && trendPoints(index).length" class="card-sparkline-wrap">
          <div
            class="card-sparkline"
            role="img"
            :aria-label="`${service.name}: ${t('mcpService.stats.trendTitle')}`"
          >
            <SparklineChart :points="trendPoints(index)" :color="trendColor(index)" :height="42" />
          </div>
          <div @click.stop @keydown.enter.stop @keydown.space.stop>
            <el-popover placement="bottom-end" :width="230" trigger="click">
              <template #reference>
                <button
                  type="button"
                  class="card-trend-caption"
                  :aria-label="`${service.name}: ${t('mcpService.stats.trendTitle')}`"
                >
                  {{ t("mcpService.cardTrendCaption") }}
                </button>
              </template>
              <div
                class="card-trend-table-wrap"
                tabindex="0"
                :aria-label="`${service.name}: ${t('mcpService.stats.trendTitle')}`"
              >
                <table class="card-trend-table">
                  <thead>
                    <tr>
                      <th scope="col">{{ t("home.stats.trendDate") }}</th>
                      <th scope="col">{{ t("mcpService.cardTrendCalls") }}</th>
                    </tr>
                  </thead>
                  <tbody>
                    <tr v-for="point in trendPoints(index)" :key="point.label">
                      <td>{{ point.label }}</td>
                      <td>{{ point.value }}</td>
                    </tr>
                  </tbody>
                </table>
              </div>
            </el-popover>
          </div>
        </div>
      </div>

      <h3 class="card-name" :title="service.name">{{ service.name }}</h3>
      <p class="card-desc">
        <span class="card-endpoint font-mono" :title="endpointText(service)">{{
          endpointText(service)
        }}</span>
        <span class="card-meta">
          <StatusBadge :tone="statusTone(service.status)" dot>
            {{ statusLabel(service.status) }}
          </StatusBadge>
          <span v-if="statsOf(index)">
            {{ t("mcpService.stats.successRate") }}
            {{ Math.round(statsOf(index)?.success_rate ?? 0) }}%
          </span>
        </span>
      </p>
    </article>
  </div>
</template>

<style scoped>
.service-card-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 18px;
}

.service-card {
  position: relative;
  min-height: 188px;
  padding: 20px;
  border: 1px solid var(--ep-border-color-lighter);
  border-radius: var(--radius-panel);
  background: var(--surface-default);
  cursor: pointer;
  transition:
    transform var(--xiaoai-motion),
    border-color var(--xiaoai-motion);
}

.service-card:hover {
  transform: translateY(-3px);
  border-color: var(--stroke-strong);
}

.service-card:focus-visible {
  outline: 2px solid var(--ep-color-primary);
  outline-offset: 3px;
}

.card-topline {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.card-icon {
  display: grid;
  place-items: center;
  width: 42px;
  height: 42px;
  color: var(--ink-secondary);
}

.card-arrow {
  display: grid;
  place-items: center;
  padding: 4px;
  border-radius: var(--radius-control);
  color: var(--ep-text-color-placeholder);
  transition:
    transform var(--xiaoai-motion),
    color var(--xiaoai-motion);
}

.service-card:hover .card-arrow {
  color: var(--ep-color-primary);
  transform: translate(2px, -2px);
}

.card-stat-row {
  display: flex;
  align-items: end;
  justify-content: space-between;
  gap: 14px;
  margin-top: 16px;
}

.card-sparkline-wrap {
  width: 112px;
  flex: 0 0 112px;
  text-align: right;
}

.card-sparkline {
  height: 42px;
}

.card-trend-caption {
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--ep-text-color-placeholder);
  cursor: pointer;
  font-size: var(--font-size-support);
  line-height: 1.2;
  text-decoration: underline dotted;
  text-underline-offset: 2px;
}

.card-trend-caption:focus-visible {
  outline: 2px solid var(--ep-color-primary);
  outline-offset: 2px;
  border-radius: var(--radius-control);
}

.card-trend-table-wrap {
  max-height: 190px;
  overflow-y: auto;
}

.card-trend-table {
  width: 100%;
  border-collapse: collapse;
  font-size: var(--font-size-support);
}

.card-trend-table th,
.card-trend-table td {
  padding: 5px 6px;
  text-align: left;
}

.card-trend-table th {
  color: var(--ep-text-color-secondary);
  font-weight: 650;
}

.card-trend-table td {
  color: var(--ep-text-color-regular);
}

.card-trend-table th:last-child,
.card-trend-table td:last-child {
  text-align: right;
}

.card-count {
  color: var(--ep-text-color-primary);
  font-size: 32px;
  font-weight: 760;
  letter-spacing: -0.04em;
  line-height: 1;
}

.card-count-label {
  margin-top: 6px;
  color: var(--ep-text-color-secondary);
  font-size: var(--font-size-support);
  line-height: 1.2;
}

.count-skeleton {
  display: inline-block;
  width: 54px;
  height: 34px;
  border-radius: var(--radius-control);
  background: var(--ep-fill-color);
}

.card-name {
  margin: 8px 0 0;
  overflow: hidden;
  color: var(--ep-text-color-secondary);
  font-size: var(--font-size-body);
  font-weight: 650;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.card-desc {
  margin: 10px 0 12px;
  color: var(--ep-text-color-regular);
  font-size: var(--font-size-body);
  line-height: 1.65;
}

.card-endpoint {
  display: block;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.card-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 8px;
  margin-top: 6px;
  color: var(--ep-text-color-secondary);
  font-size: var(--font-size-support);
}

.card-empty {
  padding: 32px 0;
}

@media (width < 1100px) {
  .service-card-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (width < 768px) {
  .service-card-grid {
    grid-template-columns: 1fr;
  }
}
</style>
