<script setup lang="ts">
import { computed } from "vue";
import { ArrowUpRight, ChevronDown, RefreshCw } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import { Button } from "~/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "~/components/ui/collapsible";
import type { StatusTone } from "~/components/common/StatusBadge.vue";
import type {
  ServiceReleaseCheck,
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
}>();
defineEmits<{ refresh: [] }>();
const { t } = useI18n();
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
  if (report.warnings) return { tone: "warning", text: txt("withWarnings") };
  return { tone: "success", text: txt("noBlockers") };
});
const firstSubject = computed(
  () =>
    props.report?.subjects.find((subject) => subject.check?.blockers.length)?.id ??
    props.report?.subjects.find((subject) => !subject.check)?.id ??
    props.report?.subjects[0]?.id,
);
function subjectStatus(subject: ScopedReleaseSubject): { tone: StatusTone; text: string } {
  const data = subject.check;
  if (!data) return { tone: "neutral", text: txt("subjectUnknown") };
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
    ? `${servicePath.value}/scope`
    : line.code === "WRITE_TOOLS_ENABLED"
      ? `${servicePath.value}/tools`
      : undefined;
</script>

<template>
  <WorkSurface :title="t('mcpService.release.checkTitle')" :description="txt('subtitle')">
    <template #actions>
      <Button
        type="button"
        size="sm"
        variant="outline"
        :disabled="checking"
        @click="$emit('refresh')"
      >
        <RefreshCw class="size-4 shrink-0" aria-hidden="true" />
        {{ txt(failed ? "retry" : "refresh") }}
      </Button>
    </template>
    <div
      v-if="pending"
      v-loading="true"
      class="surface-placeholder"
      role="status"
      :aria-label="txt('checking')"
    />
    <div v-else class="release-preflight">
      <div class="release-preflight-status" role="status">
        <StatusBadge :tone="status.tone">{{ status.text }}</StatusBadge>
        <span v-if="failed" class="release-status-copy">{{
          txt(report ? "refreshFailed" : "checkFailed")
        }}</span>
        <span v-else-if="report && !report.complete" class="release-status-copy">
          {{ t("mcpService.release.workbench.partialHelp", { count: report.blockers }) }}
        </span>
      </div>
      <template v-if="report">
        <p v-if="activeVersion" class="release-preflight-note">
          {{ t("mcpService.release.workbench.liveUnchanged", { version: activeVersion }) }}
        </p>
        <p v-else class="release-preflight-note">{{ txt("previewOnly") }}</p>
        <PageSection v-if="report.subjects.length" :title="txt('subjects')" :level="3">
          <ul class="release-groups">
            <li v-for="subject in report.subjects" :key="subject.id">
              <Collapsible :default-open="subject.id === firstSubject">
                <CollapsibleTrigger class="release-group-trigger">
                  <ChevronDown class="release-group-chevron size-4" aria-hidden="true" />
                  <span class="release-group-name">{{ subject.name }}</span>
                  <StatusBadge :tone="subjectStatus(subject).tone">{{
                    subjectStatus(subject).text
                  }}</StatusBadge>
                </CollapsibleTrigger>
                <CollapsibleContent class="release-group-content">
                  <p v-if="!subject.check" class="release-preflight-note">
                    {{ txt("subjectUnknownHelp") }}
                  </p>
                  <template v-else>
                    <ul
                      v-if="preflightQualityGroups(subject.check).length"
                      class="release-group-issues"
                    >
                      <li
                        v-for="group in preflightQualityGroups(subject.check)"
                        :key="group.reason"
                      >
                        <span>{{
                          t(`subjectWorkspace.impact.preflight.reasons.${group.reason}.title`)
                        }}</span>
                        <StatusBadge :tone="group.blockers ? 'danger' : 'warning'">
                          {{
                            group.blockers
                              ? quantity(group.blockers, "blockers")
                              : quantity(group.warnings, "warnings")
                          }}
                        </StatusBadge>
                      </li>
                    </ul>
                    <ul class="release-group-issues">
                      <template v-for="row in subject.rows" :key="row.key">
                        <template v-if="row.key !== 'validation'">
                          <li v-for="(line, i) in row.lines" :key="i">
                            <span>{{ lineText(line) }}</span>
                            <StatusBadge :tone="line.blocking ? 'danger' : 'warning'">
                              {{ quantity(line.count, line.blocking ? "blockers" : "warnings") }}
                            </StatusBadge>
                          </li>
                        </template>
                      </template>
                    </ul>
                    <div class="release-group-links">
                      <Button
                        v-if="preflightQualityGroups(subject.check).length"
                        size="sm"
                        variant="outline"
                        as-child
                      >
                        <RouterLink
                          :to="`${subjectPath(subject)}/validation`"
                          :aria-label="
                            t('mcpService.release.workbench.subjectQualityNamed', {
                              name: subject.name,
                            })
                          "
                        >
                          {{ txt("subjectQuality") }}
                          <ArrowUpRight class="size-4" aria-hidden="true" />
                        </RouterLink>
                      </Button>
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
          <RouterLink :to="`${servicePath}/scope`" class="surface-link">{{
            txt("viewScope")
          }}</RouterLink>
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
  gap: 6px 10px;
}
.release-preflight-note,
.release-status-copy {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}
.release-preflight :deep(.page-section + .page-section) {
  margin-top: 0;
  padding-top: 12px;
}
.release-groups {
  border-block-start: 1px solid var(--stroke-default);
}
.release-groups > li {
  border-block-end: 1px solid var(--stroke-default);
}
.release-group-trigger {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr) auto;
  align-items: center;
  gap: 8px;
  width: 100%;
  min-height: 44px;
  padding: 6px 4px;
  font-weight: 600;
  text-align: start;
}
.release-group-trigger:hover {
  background: var(--surface-subtle);
}
.release-group-trigger:focus-visible {
  outline: 2px solid var(--brand-link);
  outline-offset: -2px;
}
.release-group-chevron {
  color: var(--ink-secondary);
  transform: rotate(-90deg);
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
  align-items: center;
  justify-content: space-between;
  gap: 4px 12px;
  padding-block: 4px;
  font-size: var(--font-size-support);
  overflow-wrap: anywhere;
}
.release-group-links {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 12px;
  margin-top: 6px;
}
.release-source-list {
  display: grid;
  gap: 4px;
  margin-bottom: 8px;
  overflow-wrap: anywhere;
}
</style>
