<script setup lang="ts">
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import { useRoute } from "vue-router";
import type { StatusTone } from "~/components/common/StatusBadge.vue";
import {
  buildReleaseChecks,
  subjectIssuePath,
  type ReleaseCheckRow,
  type ReleaseIssueLine,
} from "~/composables/useServiceRelease";
import {
  useSubjectCheck,
  useSubjectServices,
  type SubjectService,
} from "~/composables/useSubjectWorkbench";

defineOptions({ inheritAttrs: false });
const props = defineProps<{ subjectId: string }>();

const { t } = useI18n();
const route = useRoute();
const services = useSubjectServices(() => props.subjectId);
const check = useSubjectCheck(() => props.subjectId);

// Read-only tools are a service setting; this tab shows what the subject itself contributes.
// The scope row only carries the subject's missing tables and dangling relations here, so it
// and the catch-all row appear only when they report something.
const ALWAYS_SHOWN = new Set(["metrics", "ontology", "validation"]);
const rows = computed(() =>
  check.data.value
    ? buildReleaseChecks({
        scopeEmpty: false,
        writeTools: 0,
        subjects: [{ subjectId: props.subjectId, check: check.data.value }],
      }).filter(
        (row) =>
          ALWAYS_SHOWN.has(row.key) ||
          ((row.key === "scope" || row.key === "other") && row.lines.length),
      )
    : [],
);
const blockers = computed(() => rows.value.reduce((total, row) => total + row.blockers, 0));

const rowBadge = (row: ReleaseCheckRow): { tone: StatusTone; text: string } => {
  if (row.blockers) {
    return { tone: "danger", text: t("mcpService.release.blockers", { count: row.blockers }) };
  }
  if (row.warnings) {
    return { tone: "warning", text: t("mcpService.release.warnings", { count: row.warnings }) };
  }
  return { tone: "success", text: t("mcpService.release.pass") };
};

const lineText = (line: ReleaseIssueLine) =>
  line.message ?? t(`mcpService.release.codes.${line.code}`, { count: line.count });

/** Issues without a dedicated subject tab land on this tab, so they get no fix link. */
const fixLink = (line: ReleaseIssueLine) => {
  const path = subjectIssuePath(props.subjectId, line.code, line.resourceId);
  return path.endsWith("/impact") ? undefined : { path, query: route.query };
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
  <div class="impact-workspace">
    <WorkspaceColumns :columns="['minmax(0, 2fr)', 'minmax(0, 1fr)']" :collapse="900">
      <WorkSurface
        :title="t('subjectWorkspace.impact.servicesTitle')"
        :description="t('subjectWorkspace.impact.servicesSubtitle')"
      >
        <div v-if="services.isPending.value" v-loading="true" class="surface-placeholder" />
        <p v-else-if="services.isError.value" class="surface-empty">{{ t("common.loadFailed") }}</p>
        <table v-else-if="services.data.value?.length" class="summary-table">
          <colgroup>
            <col />
            <col class="w-[18%]" />
            <col class="w-[14%]" />
            <col class="w-[20%]" />
            <col class="w-[16%]" />
          </colgroup>
          <thead>
            <tr>
              <th scope="col">{{ t("subjectWorkspace.impact.service") }}</th>
              <th scope="col">{{ t("subjectWorkspace.impact.status") }}</th>
              <th scope="col">{{ t("subjectWorkspace.impact.liveVersion") }}</th>
              <th scope="col">{{ t("subjectWorkspace.impact.draft") }}</th>
              <th scope="col" class="is-num">
                <span class="sr-only">{{ t("common.actions") }}</span>
              </th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="entry in services.data.value" :key="entry.service.id">
              <td :title="entry.service.name">
                <RouterLink :to="servicePath(entry)">{{ entry.service.name }}</RouterLink>
              </td>
              <td>
                <StatusBadge :tone="statusOf(entry).tone" dot>{{
                  statusOf(entry).text
                }}</StatusBadge>
              </td>
              <td :class="{ 'is-muted': !versionOf(entry) }">
                {{ versionOf(entry) ? `v${versionOf(entry)}` : t("mcpService.notPublished") }}
              </td>
              <td :class="{ 'is-muted': !entry.changes }">{{ draftText(entry) }}</td>
              <td class="is-num">
                <RouterLink v-if="entry.editable" :to="`${servicePath(entry)}/version`">
                  {{ t("subjectWorkspace.impact.goPublish") }}
                </RouterLink>
              </td>
            </tr>
          </tbody>
        </table>
        <p v-else class="surface-empty">{{ t("subjectWorkspace.impact.servicesEmpty") }}</p>

        <p class="surface-note">{{ t("subjectWorkspace.impact.note") }}</p>
      </WorkSurface>

      <WorkSurface
        :title="t('subjectWorkspace.impact.checkTitle')"
        :description="t('subjectWorkspace.impact.checkSubtitle')"
      >
        <template #actions>
          <StatusBadge v-if="check.data.value && blockers" tone="danger">
            {{ t("mcpService.release.blockers", { count: blockers }) }}
          </StatusBadge>
          <StatusBadge v-else-if="check.data.value" tone="success">
            {{ t("mcpService.release.pass") }}
          </StatusBadge>
        </template>

        <div v-if="check.isPending.value" v-loading="true" class="surface-placeholder" />
        <p v-else-if="check.isError.value" class="surface-empty">
          {{ t("mcpService.release.checkFailed") }}
        </p>
        <ul v-else class="check-list">
          <li v-for="row in rows" :key="row.key" class="check-row">
            <div class="check-row-head">
              <span>{{ t(`mcpService.release.rows.${row.key}`) }}</span>
              <StatusBadge :tone="rowBadge(row).tone">{{ rowBadge(row).text }}</StatusBadge>
            </div>
            <ul v-if="row.lines.length" class="check-lines">
              <li v-for="line in row.lines" :key="`${line.code}-${line.blocking}-${line.message}`">
                <span :class="{ 'is-blocking': line.blocking }">{{ lineText(line) }}</span>
                <RouterLink v-if="fixLink(line)" :to="fixLink(line)!" class="check-fix">
                  {{ t("mcpService.release.fix") }}
                </RouterLink>
              </li>
            </ul>
          </li>
        </ul>
      </WorkSurface>
    </WorkspaceColumns>
  </div>
</template>

<style scoped>
.impact-workspace {
  min-width: 0;
}
</style>
