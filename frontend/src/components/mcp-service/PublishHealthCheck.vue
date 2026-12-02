<script setup lang="ts">
import { onMounted, ref } from "vue";
import { useI18n } from "vue-i18n";
import { getDataScope } from "~/api/mcp-service";
import { listTools } from "~/api/mcp-tool";
import { listMetrics } from "~/api/metric";
import { getSubjectPublishCheck, listValidationCases } from "~/api/validation-case";
import { notifyError } from "~/api/http";
import StatusBadge, { type StatusTone } from "~/components/common/StatusBadge.vue";

type HealthStatus = "pass" | "warning" | "error";

interface HealthCheckItem {
  key: string;
  status: HealthStatus;
  title: string;
  detail: string;
  tab?: string;
}

const STATUS_META: Record<HealthStatus, { tone: StatusTone; label: string }> = {
  pass: { tone: "success", label: "mcpService.health.statusPass" },
  warning: { tone: "warning", label: "mcpService.health.statusWarning" },
  error: { tone: "danger", label: "mcpService.health.statusError" },
};

const props = defineProps<{ serviceId: string }>();
const emit = defineEmits<{ navigate: [tab: string] }>();
const { t } = useI18n();
const loading = ref(false);
const checks = ref<HealthCheckItem[]>([]);

async function loadChecks() {
  loading.value = true;
  try {
    const [scope, tools] = await Promise.all([
      getDataScope(props.serviceId),
      listTools(props.serviceId),
    ]);
    const subjectScopes = (scope.items || []).filter((item) => item.scope_type === "SUBJECT");
    const writeTools = tools.prebuilt.filter(
      (tool) =>
        ["UPDATE_TABLE_INFO", "UPDATE_COLUMN_INFO", "UPSERT_TERM"].includes(tool.tool_type) &&
        tool.enabled,
    );
    let validationIssues = 0;
    let staleCases = 0;
    let metricsWithoutTime = 0;
    let relationScopeIssues = 0;
    for (const subjectId of [...new Set(subjectScopes.map((item) => item.reference_id))]) {
      const [metricPage, validationPage, publishCheck] = await Promise.all([
        listMetrics(subjectId, 1, 100),
        listValidationCases(subjectId, 1, 100),
        getSubjectPublishCheck(subjectId),
      ]);
      const metrics = metricPage.data || [];
      validationIssues += (validationPage.data || []).filter(
        (item) => item.enabled !== false && ["FAIL", "ERROR"].includes(item.last_status || ""),
      ).length;
      staleCases += (validationPage.data || []).filter((item) => {
        const metric = metrics.find((entry) => entry.id === item.metric_id);
        return (
          item.enabled !== false &&
          item.last_metric_revision &&
          metric?.revision &&
          item.last_metric_revision < metric.revision
        );
      }).length;
      metricsWithoutTime += metrics.filter((item) => !item.time_field).length;
      relationScopeIssues += publishCheck.blockers.filter(
        (issue) => issue.code === "DANGLING_RELATION",
      ).length;
    }
    checks.value = [
      {
        key: "scope",
        status: relationScopeIssues ? "error" : "pass",
        title: t("mcpService.health.scopeRelations"),
        detail: relationScopeIssues
          ? t("mcpService.health.scopeRelationsBlocked", { count: relationScopeIssues })
          : t("mcpService.health.scopeRelationsPass"),
        tab: "scope",
      },
      {
        key: "time",
        status: metricsWithoutTime ? "warning" : "pass",
        title: t("mcpService.health.timeWindows"),
        detail: metricsWithoutTime
          ? t("mcpService.health.timeWindowsWarn", { count: metricsWithoutTime })
          : t("mcpService.health.timeWindowsPass"),
        tab: "scope",
      },
      {
        key: "validation",
        status: validationIssues ? "error" : staleCases ? "warning" : "pass",
        title: t("mcpService.health.validation"),
        detail: validationIssues
          ? t("mcpService.health.validationFailed", { count: validationIssues })
          : staleCases
            ? t("mcpService.health.validationStale", { count: staleCases })
            : t("mcpService.health.validationPass"),
        tab: "scope",
      },
      {
        key: "write",
        status: writeTools.length ? "error" : "pass",
        title: t("mcpService.health.writeTools"),
        detail: writeTools.length
          ? t("mcpService.health.writeToolsEnabled", { count: writeTools.length })
          : t("mcpService.health.writeToolsPass"),
        tab: "tools",
      },
    ];
  } catch (error) {
    notifyError(error, t("common.loadFailed"));
    checks.value = [
      {
        key: "error",
        status: "warning",
        title: t("mcpService.health.unavailable"),
        detail: t("mcpService.health.unavailableDetail"),
      },
    ];
  } finally {
    loading.value = false;
  }
}

onMounted(loadChecks);
</script>

<template>
  <div
    v-loading="loading"
    class="rounded-[var(--radius-panel)] border border-[var(--ep-border-color-lighter)] bg-[var(--ep-fill-color-lighter)] p-3"
  >
    <div
      class="mb-2 border-b border-[var(--ep-border-color-lighter)] pb-1.5 text-xs font-semibold text-[var(--ep-text-color-primary)]"
    >
      {{ t("mcpService.health.title") }}
    </div>
    <div class="flex flex-col gap-2">
      <div
        v-for="check in checks"
        :key="check.key"
        class="flex items-start gap-2"
        :data-status="check.status"
      >
        <div class="min-w-0 flex-1 text-xs">
          <div class="flex flex-wrap items-center gap-2">
            <StatusBadge :tone="STATUS_META[check.status].tone">
              {{ t(STATUS_META[check.status].label) }}
            </StatusBadge>
            <span class="font-semibold text-[var(--ep-text-color-primary)]">{{ check.title }}</span>
          </div>
          <div class="mt-1 leading-5 text-[var(--ep-text-color-secondary)]">
            {{ check.detail }}
          </div>
        </div>
        <el-button
          v-if="check.tab"
          type="primary"
          link
          size="small"
          @click="emit('navigate', check.tab)"
          >{{ t("mcpService.health.review") }}</el-button
        >
      </div>
    </div>
  </div>
</template>
