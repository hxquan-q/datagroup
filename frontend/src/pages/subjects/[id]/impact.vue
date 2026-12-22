<script setup lang="ts">
import { ArrowRight, ChevronDown, RefreshCw } from "@lucide/vue";
import { computed, nextTick, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import { useRoute, useRouter } from "vue-router";
import { normalizeError } from "~/api/error";
import type { StatusTone } from "~/components/common/StatusBadge.vue";
import { Button } from "~/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "~/components/ui/collapsible";
import { serviceVersionText } from "~/components/mcp-service/serviceVersion";
import {
  activeQualityReason,
  PREFLIGHT_QUALITY_ANCHOR,
  preflightQualityGroups,
  qualityChecksFromImpact,
  qualityCaseFromImpact,
  verifiedCasesForGroup,
  type QualityReason,
} from "~/components/subject/subject-preflight-quality";
import {
  buildReleaseChecks,
  subjectIssueLink,
  type ReleaseCheckRow,
  type ReleaseIssueLine,
} from "~/composables/useServiceRelease";
import {
  useSubjectCheck,
  useSubjectServices,
  useSubjectValidations,
  type SubjectService,
} from "~/composables/useSubjectWorkbench";

defineOptions({ inheritAttrs: false });
const props = defineProps<{ subjectId: string }>();
const { t } = useI18n();
const route = useRoute();
const router = useRouter();
const services = useSubjectServices(() => props.subjectId);
const check = useSubjectCheck(() => props.subjectId);
const cases = useSubjectValidations(() => props.subjectId);

const snapshot = computed(() => check.data.value);
const detectedBlockers = computed(() => snapshot.value?.blockers.length ?? 0);
const hasWarnings = computed(() => Boolean(snapshot.value?.warnings.length));
const blockerText = (count: number) =>
  count === 1
    ? t("subjectWorkspace.impact.preflight.oneBlocker")
    : t("mcpService.release.blockers", { count });
const warningText = (count: number) =>
  count === 1
    ? t("subjectWorkspace.impact.preflight.oneWarning")
    : t("mcpService.release.warnings", { count });
const groups = computed(() => (snapshot.value ? preflightQualityGroups(snapshot.value) : []));
const selectedReason = computed(() => activeQualityReason(route.query, groups.value));
const root = ref<HTMLElement>();
let focusedSubject = "";
watch(
  [() => route.hash, () => props.subjectId, check.isFetching, root],
  async ([hash, subject, fetching, panel]) => {
    if (hash !== PREFLIGHT_QUALITY_ANCHOR) {
      focusedSubject = "";
      return;
    }
    if (!panel || fetching || focusedSubject === subject) return;
    await nextTick();
    if (
      !panel.isConnected ||
      route.hash !== PREFLIGHT_QUALITY_ANCHOR ||
      props.subjectId !== subject
    )
      return;
    const target =
      panel.querySelector<HTMLElement>("[data-preflight-selected='true']") ??
      panel.querySelector<HTMLElement>(PREFLIGHT_QUALITY_ANCHOR);
    if (!target) return;
    target.focus();
    focusedSubject = subject;
  },
  { flush: "post", immediate: true },
);
const verifiedQualityRead = computed(
  () => cases.isSuccess.value && !cases.isFetching.value && !cases.isError.value,
);
const verifiedTargets = computed(
  () =>
    new Map(
      groups.value.map((group) => [
        group.reason,
        verifiedQualityRead.value && !check.isError.value && !check.isFetching.value
          ? verifiedCasesForGroup(group, props.subjectId, cases.data.value ?? [])
          : [],
      ]),
    ),
);
const hasTargets = computed(() =>
  [...verifiedTargets.value.values()].some((targets) => targets.length),
);
const canRetryQuality = computed(
  () => cases.isError.value && ![401, 403, 404].includes(normalizeError(cases.error.value).status),
);
const qualityLocation = computed(() =>
  qualityChecksFromImpact(props.subjectId, selectedReason.value, route.query),
);
function toggleReason(reason: QualityReason, open: boolean) {
  if (!open && selectedReason.value !== reason) return;
  void router.replace({ query: { ...route.query, impact_reason: open ? reason : "none" } });
}

const rows = computed(() =>
  snapshot.value
    ? buildReleaseChecks({
        scopeEmpty: false,
        writeTools: 0,
        subjects: [{ subjectId: props.subjectId, check: snapshot.value }],
      }).filter(
        (row) =>
          row.key === "metrics" ||
          row.key === "ontology" ||
          ((row.key === "scope" || row.key === "other") && row.lines.length),
      )
    : [],
);
const rowBadge = (row: ReleaseCheckRow): { tone: StatusTone; text: string } => {
  if (row.blockers) return { tone: "danger", text: blockerText(row.blockers) };
  if (row.warnings) return { tone: "warning", text: warningText(row.warnings) };
  return { tone: "success", text: t("mcpService.release.pass") };
};

const lineText = (line: ReleaseIssueLine) =>
  line.message ?? t(`mcpService.release.codes.${line.code}`, { count: line.count });
const fixLink = (line: ReleaseIssueLine) => {
  const { path, query } = subjectIssueLink(props.subjectId, line.code, line.resourceId);
  return path.endsWith("/impact") ? undefined : { path, query: { ...route.query, ...query } };
};

const servicePath = (entry: SubjectService) =>
  `/mcp-services/${encodeURIComponent(entry.service.id)}`;
const statusOf = (entry: SubjectService): { tone: StatusTone; text: string } => {
  switch (entry.service.status) {
    case "PUBLISHED":
      return { tone: "success", text: t("mcpService.status.published") };
    case "DISABLED":
      return { tone: "warning", text: t("mcpService.status.disabled") };
    default:
      return { tone: "neutral", text: t("mcpService.status.draft") };
  }
};
const versionOf = (entry: SubjectService) =>
  entry.diff.active_version_number ?? entry.service.active_version_number;
const draftText = (entry: SubjectService) => {
  if (!versionOf(entry)) return t("mcpService.release.firstRelease");
  return entry.changes
    ? t("mcpService.draftCount", { count: entry.changes })
    : t("mcpService.noDraftChanges");
};
</script>

<template>
  <div ref="root" class="impact-workspace">
    <WorkspaceColumns :columns="['minmax(0, 1fr)', 'minmax(260px, 320px)']" :collapse="900">
      <WorkSurface
        :id="PREFLIGHT_QUALITY_ANCHOR.slice(1)"
        tabindex="-1"
        :title="t('subjectWorkspace.impact.checkTitle')"
        :description="t('subjectWorkspace.impact.checkSubtitle')"
      >
        <template #actions>
          <Button
            v-if="snapshot"
            type="button"
            size="sm"
            variant="outline"
            :disabled="check.isFetching.value"
            @click="check.refetch()"
          >
            <RefreshCw class="size-4" aria-hidden="true" />
            {{ t("subjectWorkspace.impact.preflight.refresh") }}
          </Button>
        </template>
        <div
          v-if="check.isPending.value"
          v-loading="true"
          class="surface-placeholder"
          role="status"
          :aria-label="t('subjectWorkspace.impact.preflight.checking')"
        />
        <div v-else-if="!snapshot" class="impact-problem">
          <p role="alert">{{ t("mcpService.release.checkFailed") }}</p>
          <Button type="button" size="sm" variant="outline" @click="check.refetch()">
            {{ t("subjectWorkspace.impact.preflight.retry") }}
          </Button>
        </div>
        <div v-else class="impact-check-content">
          <div class="impact-outcome" role="status">
            <span
              v-if="check.isFetching.value || check.isError.value"
              class="impact-outcome-status"
              data-tone="neutral"
            >
              {{ t("subjectWorkspace.impact.preflight.previous") }}
            </span>
            <span v-else-if="detectedBlockers" class="impact-outcome-status" data-tone="danger">
              {{ blockerText(detectedBlockers) }}
            </span>
            <span v-else-if="hasWarnings" class="impact-outcome-status" data-tone="warning">
              {{ t("subjectWorkspace.impact.preflight.withWarnings") }}
            </span>
            <span v-else class="impact-outcome-status" data-tone="success">
              {{ t("mcpService.release.pass") }}
            </span>
            <span v-if="check.isFetching.value">{{
              t("subjectWorkspace.impact.preflight.checking")
            }}</span>
            <span v-else-if="check.isError.value">{{
              t("subjectWorkspace.impact.preflight.cachedFailure")
            }}</span>
            <span v-else>{{ t("subjectWorkspace.impact.preflight.draftOnly") }}</span>
          </div>

          <PageSection
            :title="t('mcpService.release.rows.validation')"
            :description="t('subjectWorkspace.impact.preflight.qualityContext')"
            :level="3"
          >
            <ul v-if="groups.length" class="impact-reasons">
              <li v-for="group in groups" :key="group.reason">
                <Collapsible
                  :open="group.reason === selectedReason"
                  @update:open="toggleReason(group.reason, $event)"
                >
                  <CollapsibleTrigger
                    class="impact-reason-trigger"
                    :data-preflight-selected="group.reason === selectedReason"
                  >
                    <ChevronDown class="impact-reason-chevron size-4" aria-hidden="true" />
                    <span>{{
                      t(`subjectWorkspace.impact.preflight.reasons.${group.reason}.title`)
                    }}</span>
                    <span
                      class="impact-row-status"
                      :data-tone="group.blockers ? 'danger' : 'warning'"
                    >
                      {{
                        group.blockers ? blockerText(group.blockers) : warningText(group.warnings)
                      }}
                    </span>
                  </CollapsibleTrigger>
                  <CollapsibleContent class="impact-reason-description">
                    <p>
                      {{
                        t(`subjectWorkspace.impact.preflight.reasons.${group.reason}.description`)
                      }}
                    </p>
                    <ul v-if="verifiedTargets.get(group.reason)?.length" class="impact-targets">
                      <li v-for="item in verifiedTargets.get(group.reason)" :key="item.id">
                        <RouterLink
                          :to="
                            qualityCaseFromImpact(props.subjectId, group.reason, route.query, item)
                          "
                          class="impact-target"
                        >
                          {{ t("subjectWorkspace.impact.preflight.openCase", { name: item.name }) }}
                          <ArrowRight class="size-4 shrink-0" aria-hidden="true" />
                        </RouterLink>
                      </li>
                    </ul>
                  </CollapsibleContent>
                </Collapsible>
              </li>
            </ul>
            <p v-else class="surface-note">
              {{ t("subjectWorkspace.impact.preflight.noQualityBlockers") }}
            </p>
            <div v-if="groups.length" class="impact-advance">
              <template v-if="verifiedQualityRead">
                <Button size="sm" variant="outline" as-child>
                  <RouterLink :to="qualityLocation">
                    {{ t("subjectWorkspace.impact.preflight.openQuality") }}
                    <ArrowRight class="size-4" aria-hidden="true" />
                  </RouterLink>
                </Button>
                <p>
                  {{
                    t(
                      hasTargets
                        ? "subjectWorkspace.impact.preflight.otherCases"
                        : "subjectWorkspace.impact.preflight.legacyHelp",
                    )
                  }}
                </p>
              </template>
              <template v-else-if="cases.isError.value">
                <p role="status">{{ t("subjectWorkspace.impact.preflight.qualityUnavailable") }}</p>
                <Button
                  v-if="canRetryQuality"
                  type="button"
                  size="sm"
                  variant="outline"
                  @click="cases.refetch()"
                >
                  {{ t("subjectWorkspace.impact.preflight.retryQuality") }}
                </Button>
              </template>
              <p v-else role="status">{{ t("subjectWorkspace.impact.preflight.checkingScope") }}</p>
            </div>
          </PageSection>

          <ul
            v-if="rows.length"
            class="check-list"
            :aria-label="t('subjectWorkspace.impact.preflight.otherChecks')"
          >
            <li v-for="row in rows" :key="row.key" class="check-row">
              <div class="check-row-head">
                <span>{{ t(`mcpService.release.rows.${row.key}`) }}</span>
                <span class="impact-row-status" :data-tone="rowBadge(row).tone">{{
                  rowBadge(row).text
                }}</span>
              </div>
              <ul v-if="row.lines.length" class="check-lines">
                <li v-for="(line, i) in row.lines" :key="i">
                  <span :class="{ 'is-blocking': line.blocking }">{{ lineText(line) }}</span>
                  <RouterLink v-if="fixLink(line)" :to="fixLink(line)!" class="check-fix">
                    {{ t("mcpService.release.fix") }}
                  </RouterLink>
                </li>
              </ul>
            </li>
          </ul>
        </div>
      </WorkSurface>

      <WorkSurface
        :title="t('subjectWorkspace.impact.servicesTitle')"
        :description="t('subjectWorkspace.impact.servicesSubtitle')"
      >
        <div v-if="services.isPending.value" v-loading="true" class="surface-placeholder" />
        <div v-else-if="services.isError.value && !services.data.value" class="impact-problem">
          <p role="alert">{{ t("common.loadFailed") }}</p>
          <Button type="button" size="sm" variant="outline" @click="services.refetch()">
            {{ t("common.refresh") }}
          </Button>
        </div>
        <ul v-else-if="services.data.value?.length" class="impact-services">
          <li v-for="entry in services.data.value" :key="entry.service.id">
            <div class="impact-service-name">
              <RouterLink :to="servicePath(entry)">{{ entry.service.name }}</RouterLink>
              <StatusBadge :tone="statusOf(entry).tone" dot>{{ statusOf(entry).text }}</StatusBadge>
            </div>
            <dl class="impact-service-facts">
              <div>
                <dt>{{ t("subjectWorkspace.impact.liveVersion") }}</dt>
                <dd>{{ serviceVersionText(t, entry.service.status, versionOf(entry)) }}</dd>
              </div>
              <div>
                <dt>{{ t("subjectWorkspace.impact.draft") }}</dt>
                <dd>{{ draftText(entry) }}</dd>
              </div>
            </dl>
            <RouterLink
              v-if="entry.editable"
              :to="`${servicePath(entry)}/version`"
              class="check-fix"
            >
              {{ t("subjectWorkspace.impact.goPublish") }}
            </RouterLink>
          </li>
        </ul>
        <p v-else class="surface-empty">{{ t("subjectWorkspace.impact.servicesEmpty") }}</p>
        <p class="surface-note">{{ t("subjectWorkspace.impact.note") }}</p>
      </WorkSurface>
    </WorkspaceColumns>
  </div>
</template>

<style scoped>
.impact-workspace {
  display: flex;
  flex-direction: column;
  min-width: 0;
  container-type: inline-size;
}
@container (width >= 900px) {
  .impact-workspace > .workspace-columns {
    flex: 1;
    display: flex;
    flex-direction: column;
  }
  .impact-workspace :deep(.workspace-columns-grid) {
    flex: 1;
    align-items: stretch;
  }
}
.impact-check-content {
  display: grid;
  gap: 18px;
  min-width: 0;
}
.impact-outcome,
.impact-advance {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 12px;
  padding-block: 8px;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}
.impact-outcome {
  padding-block: 2px;
}
.impact-outcome-status {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  font-size: var(--font-size-body);
  font-weight: 600;
  color: var(--ink-secondary);
}
.impact-outcome-status::before {
  content: "";
  width: 7px;
  height: 7px;
  flex: none;
  border-radius: 50%;
  background: var(--ink-muted);
}
.impact-outcome-status[data-tone="danger"] {
  color: var(--status-danger);
}
.impact-outcome-status[data-tone="danger"]::before {
  background: var(--status-danger-dot);
}
.impact-outcome-status[data-tone="warning"] {
  color: var(--status-warning);
}
.impact-outcome-status[data-tone="warning"]::before {
  background: var(--status-warning-dot);
}
.impact-outcome-status[data-tone="success"] {
  color: var(--ink-heading);
}
.impact-outcome-status[data-tone="success"]::before {
  background: var(--status-success-dot);
}
.impact-row-status {
  flex: none;
  font-size: var(--font-size-support);
  font-weight: 400;
  color: var(--ink-secondary);
}
.impact-row-status[data-tone="danger"] {
  color: var(--status-danger);
  font-weight: 600;
}
.impact-row-status[data-tone="warning"] {
  color: var(--status-warning);
  font-weight: 500;
}
.impact-row-status[data-tone="success"] {
  color: var(--ink-muted);
}
.impact-reasons,
.impact-services {
  min-width: 0;
}
.impact-reasons {
  display: grid;
  gap: 2px;
}
.impact-services {
  display: grid;
  gap: 4px;
}
.impact-reason-trigger {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr) auto;
  align-items: center;
  gap: 8px;
  width: 100%;
  min-height: 42px;
  padding: 6px 8px;
  border-radius: var(--radius-control);
  color: var(--ink-primary);
  font-weight: 500;
  text-align: start;
  transition: background-color var(--xiaoai-motion);
}
.impact-reason-trigger:hover {
  background: var(--surface-subtle);
}
.impact-reason-trigger[data-preflight-selected="true"] {
  background: var(--surface-subtle);
  font-weight: 600;
}
.impact-reason-trigger:focus-visible {
  outline: 2px solid var(--brand-link);
  outline-offset: -2px;
}
.impact-reason-chevron {
  color: var(--ink-secondary);
  transform: rotate(-90deg);
  transition: transform var(--xiaoai-motion);
}
.impact-reason-trigger[data-state="open"] .impact-reason-chevron {
  transform: rotate(0);
}
.impact-reason-description {
  padding: 0 4px 10px 28px;
  max-width: 64ch;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.6;
}
.impact-targets {
  display: grid;
  gap: 2px;
  margin-block-start: 6px;
}
.impact-target {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  max-width: 100%;
  padding-block: 3px;
  color: var(--brand-link);
  overflow-wrap: anywhere;
}
.impact-target:hover {
  text-decoration: underline;
}
.impact-target:focus-visible {
  outline: 2px solid var(--brand-link);
  outline-offset: 2px;
}

.impact-advance {
  padding-block: 12px 0;
}
.impact-advance p {
  flex: 1 1 225px;
}
.impact-problem {
  display: grid;
  justify-items: start;
  gap: 8px;
  color: var(--ink-secondary);
}
.impact-services > li {
  display: grid;
  gap: 8px;
  padding: 12px 10px;
  border-radius: var(--radius-control);
  min-width: 0;
  transition: background-color var(--xiaoai-motion);
}
.impact-services > li:hover {
  background: var(--surface-subtle);
}
.impact-service-name {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  justify-content: space-between;
}
.impact-service-name > a {
  min-width: 0;
  color: var(--brand-link);
  font-weight: 600;
  overflow-wrap: anywhere;
}
.impact-service-facts {
  display: grid;
  gap: 4px;
  font-size: var(--font-size-support);
}
.impact-service-facts > div {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}
.impact-service-facts dt {
  color: var(--ink-secondary);
}
</style>
