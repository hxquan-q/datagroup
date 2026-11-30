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
        <span class="card-icon"><Server :size="18" /></span>
        <el-tag :type="statusTagType(service.status)" size="small" effect="plain">
          {{ statusLabel(service.status) }}
        </el-tag>
        <span class="card-arrow" aria-hidden="true"><ArrowUpRight :size="16" /></span>
      </div>

      <div class="card-stat-row">
        <div class="card-count">
          <el-skeleton v-if="isStatsPending(index)" animated class="count-skeleton" />
          <template v-else>{{ statsOf(index)?.total_calls ?? 0 }}</template>
        </div>
        <div v-if="trendPoints(index).length" class="card-sparkline">
          <SparklineChart :points="trendPoints(index)" :color="chartColors.primary" :height="44" />
        </div>
      </div>

      <h3 class="card-name" :title="service.name">{{ service.name }}</h3>
      <p class="card-endpoint font-mono" :title="service.endpoint_path">
        {{ service.endpoint_path }}
      </p>
      <div class="card-meta">
        <span>{{ t("mcpService.stats.trendTitle") }}</span>
        <span v-if="statsOf(index)">
          {{ t("mcpService.stats.successRate") }}
          {{ Math.round(statsOf(index)?.success_rate ?? 0) }}%
        </span>
      </div>
    </article>
  </div>
</template>

<style scoped>
.service-card-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(280px, 1fr));
  gap: 16px;
  padding: 4px 0;
}

.service-card {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 16px;
  border: 1px solid var(--ep-border-color-lighter);
  border-radius: 10px;
  background: var(--ep-bg-color);
  cursor: pointer;
  transition:
    border-color 0.2s ease,
    box-shadow 0.2s ease;
}

.service-card:hover {
  border-color: var(--ep-color-primary-light-5);
  box-shadow: 0 4px 14px rgb(0 0 0 / 0.06);
}

.service-card:focus-visible {
  outline: 2px solid var(--ep-color-primary);
  outline-offset: 2px;
}

.card-topline {
  display: flex;
  align-items: center;
  gap: 8px;
}

.card-icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 32px;
  height: 32px;
  border-radius: 8px;
  color: var(--ep-color-primary);
  background: color-mix(in srgb, var(--ep-color-primary) 10%, transparent);
}

.card-arrow {
  margin-inline-start: auto;
  color: var(--ep-text-color-placeholder);
}

.service-card:hover .card-arrow {
  color: var(--ep-color-primary);
}

.card-stat-row {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 12px;
  min-height: 48px;
}

.card-count {
  font-size: 26px;
  font-weight: 700;
  line-height: 1.1;
  color: var(--ep-text-color-primary);
  font-variant-numeric: tabular-nums;
}

.count-skeleton {
  width: 64px;
}

.count-skeleton :deep(.el-skeleton__item) {
  height: 26px;
  border-radius: 6px;
}

.card-sparkline {
  width: 120px;
  flex: none;
}

.card-name {
  margin: 0;
  font-size: 15px;
  font-weight: 600;
  color: var(--ep-text-color-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.card-endpoint {
  margin: 0;
  font-size: 12px;
  color: var(--ep-text-color-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.card-meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-top: auto;
  padding-top: 8px;
  border-top: 1px solid var(--ep-border-color-lighter);
  font-size: 12px;
  color: var(--ep-text-color-secondary);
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
