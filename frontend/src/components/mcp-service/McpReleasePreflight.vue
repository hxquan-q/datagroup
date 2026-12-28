<script setup lang="ts">
import { computed, nextTick, ref, watch } from "vue";
import { ChevronDown, RefreshCw } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import { mcpDirectoryLocation } from "~/utils/mcp-directory";
import { useRoute, useRouter } from "vue-router";
import McpReleaseSubjectQuality from "./McpReleaseSubjectQuality.vue";
import { MCP_RELEASE_QUALITY_ANCHOR } from "./mcp-release-quality-route";
import { Button } from "~/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "~/components/ui/collapsible";
import type { StatusTone } from "~/components/common/StatusBadge.vue";
import type {
  ServiceReleaseCheck,
  ServiceReleaseProgress,
  ReleaseIssueLine,
  ScopedReleaseSubject,
} from "~/composables/useServiceRelease";
import { preflightQualityGroups } from "~/components/subject/subject-preflight-quality";

const props = defineProps<{
  serviceId: string;
  report?: ServiceReleaseCheck;
  pending: boolean;
  checking: boolean;
  failed: boolean;
  activeVersion?: number;
  retryingSubjects: boolean;
  readProgress?: ServiceReleaseProgress;
  requiresFullRefresh: boolean;
}>();
const emit = defineEmits<{ refresh: []; retryFailed: [] }>();
const { t } = useI18n();
const route = useRoute();
const router = useRouter();
const servicePath = computed(() => `/mcp-services/${encodeURIComponent(props.serviceId)}`);
const txt = (key: string) => t(`mcpService.release.workbench.${key}`);
function quantity(count: number, kind: "blockers" | "warnings") {
  if (count === 1) return txt(kind === "blockers" ? "oneBlocker" : "oneWarning");
  return t(`mcpService.release.${kind}`, { count });
}
const status = computed<{ tone: StatusTone; text: string }>(() => {
  const report = props.report;
  if (props.failed && report) return { tone: "neutral", text: txt("previous") };
  if (props.checking) return { tone: "neutral", text: txt("checking") };
  if (!report) return { tone: "neutral", text: txt("unknown") };
  if (!report.complete) return { tone: "warning", text: txt("partial") };
  if (report.blockers) return { tone: "danger", text: quantity(report.blockers, "blockers") };
  if (props.requiresFullRefresh) return { tone: "warning", text: txt("needsCompletePreflight") };
  if (report.warnings) return { tone: "warning", text: txt("withWarnings") };
  return { tone: "success", text: txt("noBlockers") };
});
const coverage = computed(() => {
  const subjects = props.report?.subjects ?? [];
  const available = subjects.filter((subject) => subject.check !== null).length;
  return subjects.length > 1 && available < subjects.length
    ? t("mcpService.release.workbench.subjectCoverage", {
        available,
        total: subjects.length,
      })
    : undefined;
});
const firstSubject = computed(
  () =>
    props.report?.subjects.find((subject) => subject.check?.blockers.length)?.id ??
    props.report?.subjects.find((subject) => !subject.check)?.id,
);
const fallbackSubject = ref<string>();
watch(
  [() => props.serviceId, () => props.report],
  ([service, report], previous) => {
    if (service !== previous?.[0]) fallbackSubject.value = undefined;
    if (!report?.subjects.some((subject) => subject.id === fallbackSubject.value))
      fallbackSubject.value = firstSubject.value;
  },
  { immediate: true },
);
const selectedSubject = computed(() => {
  const wanted = route.query.mcp_release_subject;
  if (wanted === "none") return;
  return (
    props.report?.subjects.find((subject) => subject.id === wanted)?.id ?? fallbackSubject.value
  );
});
const actionable = computed(() => Boolean(props.report) && !props.checking && !props.failed);
const missing = computed(
  () => props.report?.subjects.filter((subject) => !subject.check).length ?? 0,
);
let retryInvoker: HTMLElement | undefined;
function retryFailed(event: MouseEvent) {
  if (props.retryingSubjects || props.checking || props.failed) return;
  const control = event.currentTarget;
  retryInvoker = control instanceof HTMLElement ? control : undefined;
  emit("retryFailed");
}
watch(
  () => props.retryingSubjects,
  async (running, previous) => {
    if (running || !previous || !retryInvoker) return;
    const invoker = retryInvoker;
    retryInvoker = undefined;
    await nextTick();
    if (!invoker.isConnected && document.activeElement === document.body) {
      document.querySelector<HTMLElement>("#mcp-release-preflight [data-release-refresh]")?.focus();
    }
  },
);

let restoredService = "";
watch(
  [
    () => route.hash,
    () => props.serviceId,
    () => props.pending,
    () => props.checking,
    () => props.report,
  ],
  async ([hash, service, pending, checking]) => {
    if (hash !== MCP_RELEASE_QUALITY_ANCHOR || !route.query.mcp_release_subject) {
      restoredService = "";
      return;
    }
    if (pending || checking || restoredService === service) return;
    await nextTick();
    if (route.hash !== MCP_RELEASE_QUALITY_ANCHOR || props.serviceId !== service) return;
    const panel = document.getElementById(MCP_RELEASE_QUALITY_ANCHOR.slice(1));
    const target = panel?.querySelector<HTMLElement>("[data-release-selected='true']") ?? panel;
    if (target) {
      target.focus();
      restoredService = service;
    }
  },
  { immediate: true, flush: "post" },
);
function selectSubject(id: string, open: boolean) {
  if (!open && selectedSubject.value !== id) return;
  void router.replace({ query: { ...route.query, mcp_release_subject: open ? id : "none" } });
}
function subjectStatus(subject: ScopedReleaseSubject): { tone: StatusTone; text: string } {
  const data = subject.check;
  if (!data)
    return {
      tone: "neutral",
      text: txt(props.retryingSubjects ? "checkingSubject" : "subjectUnknown"),
    };
  if (data.blockers.length)
    return { tone: "danger", text: quantity(data.blockers.length, "blockers") };
  if (data.warnings.length)
    return { tone: "warning", text: quantity(data.warnings.length, "warnings") };
  return { tone: "success", text: txt("noBlockers") };
}
const subjectPath = (subject: ScopedReleaseSubject) =>
  `/subjects/${encodeURIComponent(subject.id)}`;
const lineText = (line: ReleaseIssueLine) =>
  line.message ?? t(`mcpService.release.codes.${line.code}`, { count: line.count });
const serviceAction = (line: ReleaseIssueLine) =>
  line.code === "SCOPE_EMPTY"
    ? mcpDirectoryLocation(route.query, `${servicePath.value}/scope`)
    : line.code === "WRITE_TOOLS_ENABLED" || line.code === "PERMISSION_DIMENSION_SQL_BYPASS"
      ? mcpDirectoryLocation(route.query, `${servicePath.value}/tools`)
      : undefined;
</script>

<template>
  <WorkSurface
    :id="MCP_RELEASE_QUALITY_ANCHOR.slice(1)"
    density="compact"
    tabindex="-1"
    :title="t('mcpService.release.checkTitle')"
    :description="txt('subtitle')"
  >
    <template #actions>
      <Button
        type="button"
        size="sm"
        variant="outline"
        :disabled="checking"
        data-release-refresh
        @click="$emit('refresh')"
      >
        <RefreshCw class="size-4 shrink-0" aria-hidden="true" />
        {{ txt(failed ? "retry" : "refresh") }}
      </Button>
    </template>
    <p v-if="readProgress && readProgress.total > 1" class="release-preflight-note" role="status">
      {{
        t("mcpService.release.workbench.subjectReads", {
          done: readProgress.completed,
          total: readProgress.total,
        })
      }}
    </p>
    <div
      v-if="pending"
      v-loading="true"
      class="surface-placeholder"
      role="status"
      :aria-label="txt('checking')"
    />
    <div v-else class="release-preflight">
      <div class="release-preflight-status" role="status">
        <span class="release-summary-status" :data-tone="status.tone">
          <span class="release-status-dot" aria-hidden="true" />{{ status.text }}
        </span>
        <span v-if="failed" class="release-status-copy">{{
          txt(report ? "refreshFailed" : "checkFailed")
        }}</span>
        <span v-else-if="retryingSubjects" class="release-status-copy">
          {{ txt("retryingFailed") }}
        </span>
        <span v-else-if="report && !report.complete" class="release-status-copy">
          {{ t("mcpService.release.workbench.partialHelp", { count: report.blockers }) }}
        </span>
        <span v-else-if="requiresFullRefresh && !checking" class="release-status-copy">
          {{ txt("retrySucceeded") }}
        </span>
      </div>
      <div v-if="actionable && missing" class="release-local-retry">
        <Button
          type="button"
          size="sm"
          variant="outline"
          :aria-disabled="retryingSubjects || undefined"
          :aria-busy="retryingSubjects || undefined"
          @click="retryFailed"
        >
          <RefreshCw
            class="size-4 shrink-0"
            :class="{ 'animate-spin': retryingSubjects }"
            aria-hidden="true"
          />
          {{ t("mcpService.release.workbench.retryFailed", { count: missing }) }}
        </Button>
      </div>
      <template v-if="report">
        <p v-if="activeVersion" class="release-preflight-note">
          {{ t("mcpService.release.workbench.liveUnchanged", { version: activeVersion }) }}
        </p>
        <p v-else class="release-preflight-note">{{ txt("previewOnly") }}</p>
        <PageSection
          v-if="report.subjects.length"
          :title="txt('subjects')"
          :description="coverage"
          :level="3"
        >
          <ul class="release-groups">
            <li v-for="subject in report.subjects" :key="subject.id">
              <Collapsible
                :open="subject.id === selectedSubject"
                @update:open="selectSubject(subject.id, $event)"
              >
                <CollapsibleTrigger
                  class="release-group-trigger"
                  :data-release-selected="subject.id === selectedSubject"
                >
                  <ChevronDown class="release-group-chevron size-4" aria-hidden="true" />
                  <span class="release-group-name">{{ subject.name }}</span>
                  <span
                    v-if="subjectStatus(subject).tone !== 'success'"
                    class="release-subject-status"
                    :data-tone="subjectStatus(subject).tone"
                    >{{ subjectStatus(subject).text }}</span
                  >
                </CollapsibleTrigger>
                <CollapsibleContent class="release-group-content">
                  <p v-if="!subject.check" class="release-preflight-note">
                    {{ txt(retryingSubjects ? "checkingSubject" : "subjectUnknownHelp") }}
                  </p>
                  <template v-else>
                    <ul class="release-group-issues">
                      <template v-for="row in subject.rows" :key="row.key">
                        <template v-if="row.key !== 'validation'">
                          <li v-for="(line, i) in row.lines" :key="i">
                            <span>{{ lineText(line) }}</span>
                            <span
                              class="release-line-count"
                              :class="{ 'is-blocking': line.blocking }"
                            >
                              {{ quantity(line.count, line.blocking ? "blockers" : "warnings") }}
                            </span>
                          </li>
                        </template>
                      </template>
                    </ul>
                    <McpReleaseSubjectQuality
                      v-if="actionable && preflightQualityGroups(subject.check).length"
                      :key="subject.id"
                      :service-id="serviceId"
                      :subject="subject"
                    />
                    <div v-if="actionable" class="release-group-links">
                      <RouterLink :to="`${subjectPath(subject)}/impact`" class="surface-link">
                        {{ txt("subjectImpact") }}
                      </RouterLink>
                    </div>
                  </template>
                </CollapsibleContent>
              </Collapsible>
            </li>
          </ul>
        </PageSection>
        <PageSection
          v-if="report.sources.length"
          :title="txt('directSources')"
          :description="txt('directSourcesHelp')"
          :level="3"
        >
          <ul class="release-source-list">
            <li v-for="source in report.sources" :key="source.id">{{ source.name }}</li>
          </ul>
          <RouterLink
            :to="mcpDirectoryLocation(route.query, `${servicePath}/scope`)"
            class="surface-link"
            >{{ txt("viewScope") }}</RouterLink
          >
        </PageSection>
        <PageSection v-if="report.serviceRows.length" :title="txt('serviceChecks')" :level="3">
          <ul class="check-lines">
            <template v-for="row in report.serviceRows" :key="row.key">
              <li v-for="line in row.lines" :key="line.code">
                <span :class="{ 'is-blocking': line.blocking }">{{ lineText(line) }}</span>
                <RouterLink v-if="serviceAction(line)" :to="serviceAction(line)!" class="check-fix">
                  {{ t("mcpService.release.fix") }}
                </RouterLink>
              </li>
            </template>
          </ul>
        </PageSection>
      </template>
    </div>
  </WorkSurface>
</template>

<style scoped>
.release-preflight {
  display: grid;
  gap: 12px;
  min-width: 0;
}
.release-preflight-status {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 12px;
}
.release-summary-status {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  color: var(--ink-secondary);
  font-size: var(--font-size-body);
  font-weight: 600;
}
.release-status-dot {
  width: 7px;
  height: 7px;
  flex: none;
  border-radius: 50%;
  background: var(--ink-muted);
}
.release-summary-status[data-tone="danger"] {
  color: var(--status-danger);
}
.release-summary-status[data-tone="danger"] .release-status-dot {
  background: var(--status-danger-dot);
}
.release-summary-status[data-tone="warning"] {
  color: var(--status-warning);
}
.release-summary-status[data-tone="warning"] .release-status-dot {
  background: var(--status-warning-dot);
}
.release-summary-status[data-tone="success"] {
  color: var(--ink-heading);
}
.release-summary-status[data-tone="success"] .release-status-dot {
  background: var(--status-success-dot);
}
.release-preflight-note,
.release-status-copy {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}
.release-preflight :deep(.page-section + .page-section) {
  margin-top: 4px;
  padding-top: 16px;
}
.release-groups {
  display: grid;
  gap: 2px;
}
.release-group-trigger {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr) auto;
  align-items: center;
  gap: 8px;
  width: 100%;
  min-height: 42px;
  padding: 6px 8px;
  border-radius: var(--radius-control);
  font-weight: 500;
  text-align: start;
  transition: background-color var(--xiaoai-motion);
}
.release-group-trigger:hover {
  background: var(--surface-subtle);
}
.release-group-trigger[data-release-selected="true"] {
  background: var(--surface-subtle);
  font-weight: 600;
}
.release-subject-status {
  font-size: var(--font-size-support);
  font-weight: 400;
  color: var(--ink-secondary);
}
.release-subject-status[data-tone="danger"] {
  color: var(--status-danger);
  font-weight: 600;
}
.release-subject-status[data-tone="warning"] {
  color: var(--status-warning);
  font-weight: 500;
}
.release-subject-status[data-tone="success"] {
  color: var(--ink-muted);
}
.release-group-trigger:focus-visible {
  outline: 2px solid var(--brand-link);
  outline-offset: -2px;
}
.release-group-chevron {
  color: var(--ink-secondary);
  transform: rotate(-90deg);
  transition: transform var(--xiaoai-motion);
}
.release-group-trigger[data-state="open"] .release-group-chevron {
  transform: rotate(0);
}
.release-group-name {
  min-width: 0;
  overflow-wrap: anywhere;
}
.release-group-content {
  padding: 0 4px 8px 28px;
}
.release-group-issues {
  display: grid;
}
.release-group-issues > li {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  justify-content: space-between;
  gap: 4px 12px;
  padding-block: 4px;
  font-size: var(--font-size-support);
  overflow-wrap: anywhere;
}
.release-line-count {
  flex: none;
  color: var(--ink-secondary);
  font-variant-numeric: tabular-nums;
}
.release-line-count.is-blocking {
  color: var(--ink-primary);
  font-weight: 500;
}
.release-group-links {
  margin-top: 6px;
}
.release-source-list {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  min-width: 0;
  margin-bottom: 8px;
}
.release-source-list li {
  max-width: 100%;
  padding: 4px 10px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
  color: var(--ink-primary);
  font-size: var(--font-size-support);
  overflow-wrap: anywhere;
}
</style>
