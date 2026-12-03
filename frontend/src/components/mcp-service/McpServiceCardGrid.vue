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
            <SparklineChart
              :points="trendPoints(index)"
              :color="'var(--brand-primary)'"
              :height="42"
            />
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
  gap: 24px;
}

.service-card {
  position: relative;
  min-height: 196px;
  padding: 24px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-card);
  background: var(--surface-default);
  box-shadow: var(--shadow-card);
  cursor: pointer;
  transition:
    transform var(--xiaoai-motion),
    box-shadow var(--xiaoai-motion),
    border-color var(--xiaoai-motion);
}

.service-card:hover {
  transform: translateY(-4px);
  border-color: var(--stroke-strong);
  box-shadow: var(--shadow-card-hover);
}

.service-card:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: 3px;
}

.card-topline {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.card-icon {
  display: grid;
  width: 40px;
  height: 40px;
  place-items: center;
  color: var(--ink-secondary);
}

.card-arrow {
  display: grid;
  padding: 4px;
  place-items: center;
  border-radius: var(--radius-pill);
  color: var(--ink-muted);
  transition:
    transform var(--xiaoai-motion),
    color var(--xiaoai-motion);
}

.service-card:hover .card-arrow {
  color: var(--brand-link);
  transform: translate(2px, -2px);
}

.card-stat-row {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 14px;
  margin-top: 16px;
}

.card-count {
  color: var(--ink-primary);
  font-size: var(--font-size-page);
  font-weight: 600;
  letter-spacing: -0.02em;
  line-height: 1;
}

.card-name {
  margin: 10px 0 0;
  overflow: hidden;
  color: var(--ink-primary);
  font-size: var(--font-size-section);
  font-weight: 600;
  line-height: 1.35;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.card-desc {
  margin: 10px 0 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-body);
  line-height: 1.55;
}

.card-endpoint {
  display: block;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.card-meta {
  display: flex;
  align-items: center;
  gap: 4px 12px;
  margin-top: 8px;
  overflow: hidden;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  white-space: nowrap;
}

.card-empty {
  padding: 40px 0;
}

@media (width < 1100px) {
  .service-card-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (width < 768px) {
  .service-card-grid {
    grid-template-columns: minmax(0, 1fr);
    gap: 16px;
  }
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
  color: var(--ink-muted);
  cursor: pointer;
  font-size: var(--font-size-support);
  line-height: 1.2;
  text-decoration: underline dotted;
  text-underline-offset: 2px;
}

.card-trend-caption:hover {
  color: var(--brand-link);
}

.card-trend-caption:focus-visible {
  border-radius: var(--radius-pill);
  outline: 2px solid var(--focus-ring);
  outline-offset: 2px;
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
  color: var(--ink-secondary);
  font-weight: 600;
}

.card-trend-table td {
  color: var(--ink-secondary);
}

.card-trend-table th:last-child,
.card-trend-table td:last-child {
  text-align: right;
}

.card-count-label {
  margin-top: 6px;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.2;
}

.count-skeleton {
  display: inline-block;
  width: 54px;
  height: 28px;
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
}
</style>
