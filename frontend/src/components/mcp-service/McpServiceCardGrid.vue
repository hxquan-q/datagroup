<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import { ArrowUpRight, Server } from "@lucide/vue";
import type { McpServiceVO } from "~/api/mcp-service";
import { getMcpUsageStats, type McpUsageStatsVO } from "~/api/mcp-usage";
import SparklineChart from "~/components/common/SparklineChart.vue";
import { useChartColors } from "~/composables/useChartColors";
import { fillDailyTrendGaps } from "~/utils/usage-stats";

const props = defineProps<{
  services: McpServiceVO[];
}>();

const emit = defineEmits<{
  detail: [service: McpServiceVO];
}>();

const { t } = useI18n();
const chartColors = useChartColors();

const TREND_DAYS = 15;

const statsById = ref<Record<string, McpUsageStatsVO | null>>({});
const statsLoading = ref(false);

watch(
  () => props.services.map((s) => s.id).join(","),
  async () => {
    const services = props.services;
    statsLoading.value = true;
    const entries = await Promise.all(
      services.map(async (service) => {
        try {
          return [service.id, await getMcpUsageStats(service.id, TREND_DAYS)] as const;
        } catch {
          return [service.id, null] as const;
        }
      }),
    );
    statsById.value = Object.fromEntries(entries);
    statsLoading.value = false;
  },
  { immediate: true },
);

function statsOf(service: McpServiceVO): McpUsageStatsVO | null {
  return statsById.value[service.id] ?? null;
}

function trendPoints(service: McpServiceVO) {
  const stats = statsOf(service);
  if (!stats?.daily_trend?.length) return [];
  return fillDailyTrendGaps(stats.daily_trend).map((item) => ({
    label: item.date,
    value: item.total_calls,
  }));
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

const hasAnyStats = computed(() => Object.values(statsById.value).some(Boolean));
</script>

<template>
  <div v-if="services.length === 0" class="card-empty">
    <el-empty :description="t('mcpService.emptyList')" />
  </div>
  <div v-else class="service-card-grid">
    <article
      v-for="service in services"
      :key="service.id"
      class="service-card"
      role="button"
      tabindex="0"
      @click="emit('detail', service)"
      @keydown.enter="emit('detail', service)"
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
          <span v-if="statsLoading && !statsOf(service)" class="count-skeleton"></span>
          <template v-else>{{ statsOf(service)?.total_calls ?? 0 }}</template>
        </div>
        <div v-if="trendPoints(service).length" class="card-sparkline">
          <SparklineChart
            :points="trendPoints(service)"
            :color="chartColors.primary"
            :height="44"
          />
        </div>
      </div>

      <h3 class="card-name" :title="service.name">{{ service.name }}</h3>
      <p class="card-endpoint" :title="service.endpoint_path">{{ service.endpoint_path }}</p>
      <div class="card-meta">
        <span>{{ t("mcpService.stats.trendTitle") }}</span>
        <span v-if="hasAnyStats">
          {{ t("mcpService.stats.successRate") }}
          {{ Math.round(statsOf(service)?.success_rate ?? 0) }}%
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
  display: inline-block;
  width: 56px;
  height: 26px;
  border-radius: 6px;
  background: var(--ep-color-info-light-8);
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
