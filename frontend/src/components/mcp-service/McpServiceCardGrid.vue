<script setup lang="ts">
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import { useQueries } from "@tanstack/vue-query";
import { ArrowUpRight, Server } from "@lucide/vue";
import type { McpServiceVO } from "~/api/mcp-service";
import { getMcpUsageStats, type McpUsageStatsVO } from "~/api/mcp-usage";
import { mcpUsageKeys } from "~/api/query-keys";
import SparklineChart from "~/components/common/SparklineChart.vue";
import { useChartColors } from "~/composables/useChartColors";
import { toTrendSparkPoints } from "~/utils/usage-stats";

const props = defineProps<{
  services: McpServiceVO[];
  hasFilter?: boolean;
}>();

const emit = defineEmits<{
  detail: [service: McpServiceVO];
}>();

const { t } = useI18n();
const chartColors = useChartColors();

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
  return toTrendSparkPoints(statsOf(index));
}

function statusLabel(status: string): string {
  const key = `mcpService.status.${status.toLowerCase()}`;
  const label = t(key);
  return label === key ? status : label;
}

function statusTagType(status: string): "success" | "info" | "warning" {
  if (status === "PUBLISHED") return "success";
  if (status === "DISABLED") return "info";
  return "warning";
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
        <el-tag :type="statusTagType(service.status)" size="small" effect="plain">
          {{ statusLabel(service.status) }}
        </el-tag>
        <span class="card-arrow" aria-hidden="true"><ArrowUpRight :size="17" /></span>
      </div>

      <div class="card-stat-row">
        <div class="card-count">
          <el-skeleton v-if="isStatsPending(index)" animated class="count-skeleton" />
          <template v-else>{{ statsOf(index)?.total_calls ?? 0 }}</template>
        </div>
        <div v-if="trendPoints(index).length" class="card-sparkline-wrap">
          <div class="card-sparkline">
            <SparklineChart
              :points="trendPoints(index)"
              :color="chartColors.primary"
              :height="42"
            />
          </div>
          <span class="card-trend-caption">{{ t("mcpService.cardTrendCaption") }}</span>
        </div>
      </div>

      <h3 class="card-name" :title="service.name">{{ service.name }}</h3>
      <p class="card-desc">
        <span class="card-endpoint font-mono" :title="service.endpoint_path">
          {{ service.endpoint_path }}
        </span>
        <span v-if="statsOf(index)" class="card-success">
          {{ t("mcpService.stats.successRate") }}
          {{ Math.round(statsOf(index)?.success_rate ?? 0) }}%
        </span>
      </p>
    </article>
  </div>
</template>

<style scoped>
.service-card-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(280px, 1fr));
  gap: 18px;
  padding: 4px 0;
}

.service-card {
  position: relative;
  display: flex;
  flex-direction: column;
  min-height: 188px;
  padding: 20px;
  border: 1px solid var(--ep-border-color-lighter);
  border-radius: 24px;
  background: color-mix(in srgb, var(--ep-bg-color) 90%, transparent);
  box-shadow: 0 14px 40px rgba(15, 23, 42, 0.05);
  cursor: pointer;
  transition:
    transform var(--xiaoai-motion),
    border-color var(--xiaoai-motion),
    box-shadow var(--xiaoai-motion);
}

.service-card:hover {
  transform: translateY(-3px);
  border-color: rgba(37, 99, 235, 0.32);
  box-shadow: 0 22px 52px rgba(37, 99, 235, 0.11);
}

.service-card:focus-visible {
  outline: 2px solid var(--ep-color-primary);
  outline-offset: 3px;
}

.card-topline {
  display: flex;
  align-items: center;
  gap: 8px;
}

.card-icon {
  display: grid;
  place-items: center;
  width: 42px;
  height: 42px;
  border-radius: 12px;
  background: linear-gradient(135deg, rgba(37, 99, 235, 0.12), rgba(6, 182, 212, 0.1));
  color: var(--ep-color-primary);
}

.card-arrow {
  display: grid;
  place-items: center;
  margin-inline-start: auto;
  padding: 4px;
  border-radius: 8px;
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

.card-count {
  color: var(--ep-text-color-primary);
  font-size: 32px;
  font-weight: 760;
  letter-spacing: -0.04em;
  line-height: 1;
}

.count-skeleton {
  width: 54px;
}

.count-skeleton :deep(.el-skeleton__item) {
  height: 34px;
  border-radius: 8px;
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
  font-size: 10px;
  line-height: 1.2;
  color: var(--ep-text-color-placeholder);
}

.card-name {
  margin: 10px 0 0;
  overflow: hidden;
  color: var(--ep-text-color-primary);
  font-size: 14px;
  font-weight: 650;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.card-desc {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 6px;
  margin: 6px 0 0;
  overflow: hidden;
  color: var(--ep-text-color-secondary);
  font-size: 12px;
  line-height: 1.5;
}

.card-endpoint {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.card-success {
  flex: none;
  color: var(--ep-text-color-placeholder);
  font-size: 11px;
}

.card-empty {
  padding: 32px 0;
}

@media (width < 768px) {
  .service-card-grid {
    grid-template-columns: 1fr;
  }
}
</style>
