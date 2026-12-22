<script setup lang="ts">
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import { useQuery } from "@tanstack/vue-query";
import type { LocationQuery } from "vue-router";
import { ChevronRight } from "@lucide/vue";
import { listMcpInvocationLogs, queryMcpUsageStats } from "~/api/mcp-usage";
import { mcpUsageKeys } from "~/api/query-keys";
import type { InfoListItem } from "~/components/common/InfoList.vue";
import { Button } from "~/components/ui/button";
import { Skeleton } from "~/components/ui/skeleton";
import { useMcpServiceAccess } from "~/composables/useMcpServiceAccess";
import { useRelativeDay } from "~/composables/datetime";

/** Runtime summary of a published service: today's calls, the latest calls and its access policy. */
const props = defineProps<{ serviceId: string; editable: boolean; query: LocationQuery }>();
const { t, locale } = useI18n();
const relativeDay = useRelativeDay();
const base = computed(() => `/mcp-services/${encodeURIComponent(props.serviceId)}`);
const sectionTo = (key: string) => ({ path: `${base.value}/${key}`, query: props.query });
const RECENT_CALLS = 5;

const stats = useQuery({
  queryKey: computed(() => mcpUsageKeys.stats(props.serviceId, 1)),
  queryFn: queryMcpUsageStats,
  meta: { inlineError: true },
});
const logs = useQuery({
  queryKey: computed(() => mcpUsageKeys.logs(props.serviceId, 1, RECENT_CALLS, "", null)),
  queryFn: ({ signal, queryKey: [, , id] }) =>
    listMcpInvocationLogs(id, 1, RECENT_CALLS, undefined, undefined, signal),
  staleTime: 0,
  meta: { inlineError: true },
});
const access = useMcpServiceAccess(
  () => props.serviceId,
  () => props.editable,
);

const number = (value: number, digits = 0) =>
  value.toLocaleString(locale.value, { maximumFractionDigits: digits });
const kpis = computed(() => {
  const today = stats.data.value;
  // Rate and duration are undefined without calls; the API reports 100% and 0 ms then.
  const called = today && today.total_calls > 0 ? today : undefined;
  return [
    {
      key: "calls",
      label: t("mcpService.runtime.todayCalls"),
      value: today ? number(today.today_calls) : "—",
    },
    {
      key: "success",
      label: t("mcpService.runtime.todaySuccessRate"),
      value: called ? `${number(called.success_rate, 1)}%` : "—",
    },
    {
      key: "duration",
      label: t("mcpService.runtime.todayAvgDuration"),
      value: called ? `${number(called.avg_duration_ms)} ms` : "—",
    },
  ];
});
const recent = computed(() => logs.data.value?.data ?? []);

const accessFacts = computed<InfoListItem[]>(() => {
  const policy = access.data.value;
  const facts: InfoListItem[] = [
    { key: "auth", label: t("mcpService.runtime.auth"), value: t("mcpService.runtime.authValue") },
  ];
  if (policy) {
    facts.push(
      {
        key: "ip",
        label: t("mcpService.runtime.sourceIp"),
        value: policy.ip_allowlist.length
          ? t("mcpService.runtime.ipRules", { count: policy.ip_allowlist.length })
          : t("mcpService.runtime.ipUnrestricted"),
      },
      {
        key: "timeout",
        label: t("mcpService.runtime.timeout"),
        value:
          policy.call_timeout_seconds == null
            ? t("mcpService.runtime.noTimeout")
            : t("mcpService.runtime.seconds", { seconds: policy.call_timeout_seconds }),
      },
    );
  }
  facts.push({
    key: "data",
    label: t("mcpService.runtime.dataPermission"),
    value: t("mcpService.runtime.dataPermissionValue"),
  });
  return facts;
});
</script>

<template>
  <div class="grid min-w-0 gap-4">
    <PageSection
      :title="t('mcpService.runtime.title')"
      :description="t('mcpService.runtime.scope')"
    >
      <template #actions>
        <RouterLink :to="{ path: '/chat', query: { service: serviceId } }" class="surface-link">
          {{ t("assistantChat.askWithService") }}
        </RouterLink>
        <Button as-child size="sm" class="runtime-primary">
          <RouterLink :to="sectionTo('connect')">{{ t("mcpService.tab.connect") }}</RouterLink>
        </Button>
      </template>
      <div
        v-if="stats.isError.value && !stats.data.value"
        role="status"
        class="flex flex-wrap items-center gap-2"
      >
        <span class="runtime-note">{{ t("mcpService.stats.statsLoadError") }}</span>
        <Button variant="outline" size="sm" class="max-md:min-h-10" @click="stats.refetch()">
          {{ t("mcpService.stats.retryStats") }}
        </Button>
      </div>
      <WorkspaceColumns
        v-else
        :columns="['repeat(3, minmax(0, 1fr))']"
        :collapse="640"
        gap="16"
        :aria-busy="stats.isPending.value"
      >
        <WorkSurface
          v-for="kpi in kpis"
          :key="kpi.key"
          density="compact"
          as="div"
          class="runtime-kpi-card"
        >
          <div class="runtime-kpi-label">{{ kpi.label }}</div>
          <Skeleton v-if="stats.isPending.value" class="mt-1 h-7 w-20" aria-hidden="true" />
          <div v-else class="runtime-kpi-value">{{ kpi.value }}</div>
        </WorkSurface>
      </WorkspaceColumns>
    </PageSection>

    <WorkspaceColumns :columns="['minmax(0, 2fr)', 'minmax(0, 1fr)']" gap="16">
      <WorkSurface density="compact" :level="3" :title="t('mcpService.runtime.recentCalls')">
        <template #actions>
          <RouterLink :to="sectionTo('stats')" class="surface-link">
            {{ t("mcpService.runtime.viewAllCalls") }}
            <ChevronRight :size="15" :stroke-width="1.75" aria-hidden="true" />
          </RouterLink>
        </template>
        <Skeleton v-if="logs.isPending.value" class="h-24 w-full" aria-hidden="true" />
        <div
          v-else-if="logs.isError.value && !logs.data.value"
          role="status"
          class="flex flex-wrap items-center gap-2"
        >
          <span class="runtime-note">{{ t("mcpService.stats.logLoadError") }}</span>
          <Button variant="outline" size="sm" class="max-md:min-h-10" @click="logs.refetch()">
            {{ t("mcpService.stats.retryLogs") }}
          </Button>
        </div>
        <p v-else-if="!recent.length" class="surface-empty">
          {{ t("mcpService.runtime.noCalls") }}
        </p>
        <div v-else class="runtime-table">
          <table class="summary-table">
            <colgroup>
              <col class="w-[24%]" />
              <col class="w-[22%]" />
              <col />
              <col class="w-[16%]" />
              <col class="w-[14%]" />
            </colgroup>
            <thead>
              <tr>
                <th scope="col">{{ t("mcpService.runtime.time") }}</th>
                <th scope="col">{{ t("mcpService.runtime.sourceIp") }}</th>
                <th scope="col">{{ t("mcpService.runtime.tool") }}</th>
                <th scope="col">{{ t("mcpService.runtime.result") }}</th>
                <th scope="col" class="is-num">{{ t("mcpService.runtime.duration") }}</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="row in recent" :key="row.id">
                <td>{{ relativeDay(row.created_at) }}</td>
                <td class="is-mono" :title="row.client_ip">{{ row.client_ip || "—" }}</td>
                <td class="is-mono" :title="row.tool_name || row.method">
                  {{ row.tool_name || row.method }}
                </td>
                <td :title="row.error_message">
                  <StatusBadge :tone="row.success ? 'success' : 'danger'">
                    {{
                      t(
                        row.success
                          ? "mcpService.stats.statusSuccess"
                          : "mcpService.stats.statusFailed",
                      )
                    }}
                  </StatusBadge>
                </td>
                <td class="is-num">{{ number(row.duration_ms) }} ms</td>
              </tr>
            </tbody>
          </table>
        </div>
      </WorkSurface>

      <WorkSurface density="compact" :level="3" :title="t('mcpService.runtime.accessStatus')">
        <template v-if="editable" #actions>
          <RouterLink :to="sectionTo('access')" class="surface-link">
            {{ t("mcpService.runtime.editAccess") }}
            <ChevronRight :size="15" :stroke-width="1.75" aria-hidden="true" />
          </RouterLink>
        </template>
        <InfoList :items="accessFacts" />
        <p v-if="editable && access.isError.value" class="runtime-note" role="status">
          {{ t("mcpService.serviceKey.loadFailed") }}
        </p>
      </WorkSurface>
    </WorkspaceColumns>
  </div>
</template>

<style scoped>
.runtime-primary,
.runtime-primary:hover {
  color: var(--brand-on-primary);
}

.runtime-kpi-card {
  transition:
    border-color var(--xiaoai-motion),
    box-shadow var(--xiaoai-motion);
}

.runtime-kpi-card:hover {
  border-color: var(--selection-border);
  box-shadow: var(--shadow-card-hover);
}

.runtime-kpi-label {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  font-weight: 600;
}

.runtime-kpi-value {
  margin-top: 6px;
  color: var(--ink-heading);
  font-size: var(--font-size-page);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  letter-spacing: -0.02em;
  line-height: 1.3;
}

.runtime-note {
  margin: 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}

.runtime-table {
  min-width: 0;
  overflow-x: auto;
}

.runtime-table .summary-table {
  min-width: 32rem;
}
</style>
