<script setup lang="ts">
import { useI18n } from "vue-i18n";
import { useQueries } from "@tanstack/vue-query";
import { ArrowUpRight } from "@lucide/vue";
import type { RouteLocationRaw } from "vue-router";
import type { McpServiceVO } from "~/api/mcp-service";
import { queryMcpUsageStats, type McpUsageStatsVO } from "~/api/mcp-usage";
import { mcpUsageKeys } from "~/api/query-keys";
import { Popover, PopoverContent, PopoverTrigger } from "~/components/ui/popover";
import { Skeleton } from "~/components/ui/skeleton";
import SparklineChart from "~/components/common/SparklineChart.vue";
import McpDirectoryActions from "./McpDirectoryActions.vue";
import McpDirectoryStatus from "./McpDirectoryStatus.vue";
import { toTrendSparkPoints } from "~/utils/usage-stats";

const props = defineProps<{
  services: McpServiceVO[];
  to: (id: string) => RouteLocationRaw;
  manageable: boolean;
}>();

const emit = defineEmits<{
  authorize: [service: McpServiceVO];
  delete: [service: McpServiceVO];
}>();

const { t } = useI18n();

const TREND_DAYS = 15;

const statsQueries = useQueries({
  queries: () =>
    props.services.map((service) => ({
      queryKey: mcpUsageKeys.stats(service.id, TREND_DAYS),
      queryFn: queryMcpUsageStats,
      staleTime: 60_000,
      meta: { inlineError: true },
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
</script>

<template>
  <ResourceCardGrid :count="services.length" class="mcp-directory-cards">
    <article v-for="(service, index) in services" :key="service.id" class="resource-card mcp-card">
      <div class="mcp-card-heading">
        <h2 class="card-name">
          <RouterLink :to="to(service.id)" :title="service.name" class="mcp-card-name">
            {{ service.name }}
          </RouterLink>
        </h2>
        <McpDirectoryActions
          v-if="manageable"
          :name="service.name"
          @authorize="emit('authorize', service)"
          @delete="emit('delete', service)"
        />
        <ArrowUpRight v-else :size="16" :stroke-width="1.75" aria-hidden="true" />
      </div>
      <p class="mcp-card-code font-mono" :title="service.code">{{ service.code }}</p>
      <McpDirectoryStatus :status="service.status" :version="service.active_version_number" />

      <div class="card-stat-row card-stat-row--split mcp-card-telemetry">
        <div class="card-count-block" :title="t('mcpService.stats.scopeNote')">
          <div class="card-count mcp-card-telemetry-count">
            <Skeleton
              v-if="isStatsPending(index)"
              class="h-4 w-10"
              :aria-label="t('mcpService.directory.loadingUsage')"
            />
            <template v-else-if="statsOf(index)">{{ statsOf(index)?.total_calls }}</template>
            <span v-else class="mcp-card-unavailable">{{
              t("mcpService.directory.usageUnavailable")
            }}</span>
          </div>
          <div class="card-count-label">{{ t("mcpService.cardCallsLabel") }}</div>
          <p v-if="statsOf(index)?.success_rate != null" class="card-count-label">
            {{ t("mcpService.stats.successRate") }} {{ Math.round(statsOf(index)!.success_rate) }}%
          </p>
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
          <Popover>
            <PopoverTrigger as-child>
              <button
                type="button"
                class="card-trend-caption"
                :aria-label="`${service.name}: ${t('mcpService.stats.trendTitle')}`"
              >
                {{ t("mcpService.cardTrendCaption") }}
              </button>
            </PopoverTrigger>
            <PopoverContent
              align="end"
              class="w-56 p-2"
              :aria-label="`${service.name}: ${t('mcpService.stats.trendTitle')}`"
            >
              <div class="card-trend-table-wrap" tabindex="0">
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
            </PopoverContent>
          </Popover>
        </div>
      </div>
    </article>
  </ResourceCardGrid>
</template>

<style scoped>
.mcp-card {
  min-width: 0;
  padding: 16px;
  cursor: default;
  transition:
    border-color var(--xiaoai-motion),
    box-shadow var(--xiaoai-motion);
}
.mcp-card:hover {
  border-color: var(--selection-border);
  box-shadow: var(--shadow-card-hover);
  transform: none;
}
.mcp-card-heading {
  display: flex;
  min-width: 0;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.mcp-card-heading > svg {
  flex: none;
  margin-inline-end: 4px;
  color: var(--ink-secondary);
}
.mcp-card-heading .card-name {
  margin: 0;
  min-width: 0;
  font-size: var(--font-size-body);
}
.mcp-card-name {
  display: block;
  color: var(--brand-link);
  overflow-wrap: anywhere;
  white-space: normal;
}
.mcp-card-name:hover {
  text-decoration: underline;
}
.mcp-card-name:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: -2px;
}
.mcp-card-code {
  margin-block: 2px 8px;
  color: var(--ink-muted);
  font-size: var(--font-size-support);
  overflow-wrap: anywhere;
  white-space: normal;
}
@media (width < 768px) {
  .mcp-card-heading {
    align-items: flex-start;
  }
  .mcp-card-heading :deep(.mcp-directory-menu-trigger) {
    flex: none;
  }
}
.mcp-card-telemetry {
  padding-block-start: 12px;
  border-block-start: 1px solid var(--stroke-default);
}

.mcp-card-telemetry-count {
  color: var(--ink-heading);
  font-size: var(--font-size-section);
  font-variant-numeric: tabular-nums;
  letter-spacing: -0.02em;
  line-height: 1.25;
}

.mcp-card-unavailable {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  letter-spacing: normal;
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
</style>
