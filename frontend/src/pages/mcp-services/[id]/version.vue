<script setup lang="ts">
import { computed, ref } from "vue";
import { useQuery, useQueryClient } from "@tanstack/vue-query";
import { ElMessage, ElMessageBox } from "element-plus";
import { useI18n } from "vue-i18n";
import { ChevronRight, RotateCw } from "@lucide/vue";
import { notifyError } from "~/api/http";
import {
  getMcpServiceSnapshots,
  publishMcpService,
  rollbackMcpService,
  type McpServiceDiffVO,
  type McpServiceSnapshotVO,
  type McpServiceVO,
} from "~/api/mcp-service";
import { mcpReleaseKeys, workbenchKeys } from "~/api/query-keys";
import { runSubjectValidations, type ValidationRunSummary } from "~/api/validation-case";
import type { StatusTone } from "~/components/common/StatusBadge.vue";
import { useRelativeDay } from "~/composables/datetime";
import {
  buildDraftChanges,
  loadServiceReleaseCheck,
  type DraftChange,
  type ReleaseCheckRow,
  type ReleaseIssueLine,
} from "~/composables/useServiceRelease";

defineOptions({ inheritAttrs: false });
const props = defineProps<{
  serviceId: string;
  service: McpServiceVO | null;
  diff: McpServiceDiffVO | null;
}>();
const emit = defineEmits<{ refresh: [] }>();

const { t } = useI18n();
const relativeDay = useRelativeDay();
const queryClient = useQueryClient();
const servicePath = computed(() => `/mcp-services/${encodeURIComponent(props.serviceId)}`);

// The gate reads subject drafts edited on other pages, so every visit re-checks without
// showing the previous visit's result while the new check runs.
const check = useQuery({
  queryKey: computed(() => mcpReleaseKeys.check(props.serviceId)),
  queryFn: ({ signal }) => loadServiceReleaseCheck(props.serviceId, signal),
  staleTime: 0,
  gcTime: 0,
});
const snapshots = useQuery({
  queryKey: computed(() => mcpReleaseKeys.snapshots(props.serviceId)),
  queryFn: ({ signal }) => getMcpServiceSnapshots(props.serviceId, signal),
  select: (list) => [...list].sort((a, b) => b.version_number - a.version_number),
});

const activeVersion = computed(() => props.service?.active_version_number);
const latestVersion = computed(
  () => snapshots.data.value?.[0]?.version_number ?? activeVersion.value ?? 0,
);
const changes = computed(() => buildDraftChanges(props.diff));
const blockers = computed(() => check.data.value?.blockers ?? 0);
const blocked = computed(() => blockers.value > 0);
const subjectIds = computed(() => check.data.value?.subjectIds ?? []);
const canPublish = computed(
  () => !!props.diff?.has_changes && !check.isPending.value && !blocked.value,
);

const hint = computed<{ tone: StatusTone; text: string }>(() => {
  if (blocked.value) return { tone: "warning", text: t("mcpService.release.hintBlocked") };
  if (props.diff && !props.diff.has_changes) {
    return { tone: "neutral", text: t("mcpService.release.hintUnchanged") };
  }
  const version = latestVersion.value + 1;
  return {
    tone: check.data.value ? "success" : "neutral",
    text:
      props.service?.status === "DISABLED"
        ? t("mcpService.release.hintNextDisabled", { version })
        : t("mcpService.release.hintNext", { version }),
  };
});

const componentLabel = (component: string) => t(`mcpService.release.components.${component}`);
const changeLink = (change: DraftChange) =>
  change.tab && change.kind !== "deleted" ? `${servicePath.value}/${change.tab}` : undefined;

const releaseNote = ref("");
const publishing = ref(false);
const rollingBack = ref<number | null>(null);

async function afterRelease() {
  emit("refresh");
  await Promise.all([
    queryClient.invalidateQueries({ queryKey: mcpReleaseKeys.all }),
    queryClient.invalidateQueries({ queryKey: workbenchKeys.all }),
  ]);
}

async function publish() {
  const status = props.service?.status;
  try {
    await ElMessageBox.confirm(
      status === "PUBLISHED"
        ? t("mcpService.publishChangesConfirmDesc")
        : status === "DISABLED"
          ? t("mcpService.publishDisabledConfirmDesc")
          : t("mcpService.publishConfirmDesc"),
      status === "PUBLISHED"
        ? t("mcpService.publishChangesConfirmTitle")
        : t("mcpService.publishConfirmTitle"),
      {
        confirmButtonText: t("mcpService.confirmPublish"),
        cancelButtonText: t("common.cancel"),
        type: "warning",
      },
    );
  } catch {
    return;
  }
  publishing.value = true;
  try {
    await publishMcpService(props.serviceId, { release_note: releaseNote.value.trim() });
    ElMessage.success(
      status === "DISABLED"
        ? t("mcpService.publishSuccessDisabled")
        : t("mcpService.publishSuccess"),
    );
    releaseNote.value = "";
    await afterRelease();
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    publishing.value = false;
  }
}

async function rollback(snapshot: McpServiceSnapshotVO) {
  try {
    await ElMessageBox.confirm(
      t("mcpService.rollbackConfirmMsg", { version: snapshot.version_number }),
      t("mcpService.rollbackConfirmTitle"),
      {
        confirmButtonText: t("common.rollback"),
        cancelButtonText: t("common.cancel"),
        type: "warning",
      },
    );
  } catch {
    return;
  }
  rollingBack.value = snapshot.version_number;
  try {
    await rollbackMcpService(props.serviceId, { target_version_number: snapshot.version_number });
    ElMessage.success(t("mcpService.rollbackSuccess"));
    await afterRelease();
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    rollingBack.value = null;
  }
}

const validating = ref(false);
const runs = ref<{ subjectId: string; summary: ValidationRunSummary }[] | null>(null);
const runTotals = computed(() => {
  if (!runs.value) return null;
  const sum = (pick: (summary: ValidationRunSummary) => number) =>
    runs.value!.reduce((total, run) => total + pick(run.summary), 0);
  return {
    total: sum((summary) => summary.total),
    pass: sum((summary) => summary.pass),
    fail: sum((summary) => summary.fail + summary.error),
    failures: runs.value.flatMap((run) =>
      run.summary.failures.map((failure) => ({ ...failure, subjectId: run.subjectId })),
    ),
  };
});

async function revalidate() {
  validating.value = true;
  try {
    runs.value = await Promise.all(
      subjectIds.value.map(async (subjectId) => ({
        subjectId,
        summary: await runSubjectValidations(subjectId),
      })),
    );
    await check.refetch();
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    validating.value = false;
  }
}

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

const subjectPath = (subjectId: string, tab: string) =>
  `/subjects/${encodeURIComponent(subjectId)}/${tab}`;

const SUBJECT_TAB_BY_CODE: Record<string, string> = {
  MISSING_TABLE: "tables",
  TIME_WINDOW_MISSING: "tables",
  DANGLING_RELATION: "relations",
  METRIC_TABLE_OUT_OF_SCOPE: "metrics",
  INVALID_METRIC_SQL: "metrics",
  FIRST_PASS_DIALECT_UNSUPPORTED: "metrics",
  METRIC_DESCRIPTION_MISSING: "metrics",
  VALIDATION_FAILED: "validation",
  VALIDATION_STALE: "validation",
  VALIDATION_ACCESS_REQUIRED: "validation",
};

const lineLink = (line: ReleaseIssueLine) => {
  if (line.code === "SCOPE_EMPTY") return `${servicePath.value}/scope`;
  if (line.code === "WRITE_TOOLS_ENABLED") return `${servicePath.value}/tools`;
  if (!line.subjectId) return undefined;
  const tab =
    SUBJECT_TAB_BY_CODE[line.code] ?? (line.code.startsWith("ONTOLOGY_") ? "concepts" : "");
  return tab ? subjectPath(line.subjectId, tab) : `/subjects/${encodeURIComponent(line.subjectId)}`;
};

const validationLink = computed(() =>
  subjectIds.value.length ? subjectPath(subjectIds.value[0], "validation") : undefined,
);

const statusLabel = computed(() => {
  switch (props.service?.status) {
    case "PUBLISHED":
      return t("mcpService.status.published");
    case "DISABLED":
      return t("mcpService.status.disabled");
    default:
      return t("mcpService.status.draft");
  }
});
const statusTone = computed<StatusTone>(() =>
  props.service?.status === "PUBLISHED"
    ? "success"
    : props.service?.status === "DISABLED"
      ? "warning"
      : "neutral",
);
</script>

<template>
  <div class="release-grid">
    <div class="release-column">
      <section class="work-surface" aria-labelledby="release-changes">
        <div class="surface-header">
          <h2 id="release-changes">{{ t("mcpService.release.changesTitle") }}</h2>
          <span class="surface-aside">
            {{
              activeVersion
                ? t("mcpService.release.compareWith", { version: activeVersion })
                : t("mcpService.release.firstRelease")
            }}
          </span>
        </div>

        <div v-if="!diff" v-loading="true" class="surface-placeholder" />
        <table v-else-if="changes.length" class="summary-table">
          <colgroup>
            <col style="width: 24%" />
            <col />
            <col style="width: 16%" />
          </colgroup>
          <thead>
            <tr>
              <th scope="col">{{ t("mcpService.release.type") }}</th>
              <th scope="col">{{ t("mcpService.release.object") }}</th>
              <th scope="col" class="is-num">{{ t("mcpService.release.change") }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="change in changes" :key="change.key">
              <td>{{ componentLabel(change.component) }}</td>
              <td :title="change.name">
                <RouterLink v-if="changeLink(change)" :to="changeLink(change)!">
                  {{ change.name ?? t("mcpService.release.wholeComponent") }}
                </RouterLink>
                <template v-else>
                  {{ change.name ?? t("mcpService.release.wholeComponent") }}
                </template>
              </td>
              <td class="is-num">{{ t(`mcpService.release.kinds.${change.kind}`) }}</td>
            </tr>
          </tbody>
        </table>
        <p v-else class="surface-empty">
          {{
            diff.has_changes
              ? t("mcpService.release.firstReleaseNote")
              : t("mcpService.release.noChanges", { version: activeVersion ?? "" })
          }}
        </p>

        <label class="release-note">
          <span>{{ t("mcpService.releaseNote") }}</span>
          <el-input
            v-model="releaseNote"
            type="textarea"
            :rows="3"
            maxlength="500"
            show-word-limit
            :disabled="!diff?.has_changes"
            :placeholder="t('mcpService.releaseNotePlaceholder')"
          />
        </label>

        <div class="release-footer">
          <span class="release-hint">
            <span class="hint-dot" :data-tone="hint.tone" aria-hidden="true" />
            {{ hint.text }}
          </span>
          <el-button
            round
            :type="blocked ? 'default' : 'primary'"
            :loading="publishing"
            :disabled="!canPublish"
            @click="publish"
          >
            {{ t("mcpService.release.publishNew") }}
          </el-button>
        </div>
      </section>

      <section class="work-surface" aria-labelledby="release-history">
        <div class="surface-header">
          <h2 id="release-history">{{ t("mcpService.release.historyTitle") }}</h2>
        </div>
        <div v-if="snapshots.isPending.value" v-loading="true" class="surface-placeholder" />
        <p v-else-if="snapshots.isError.value" class="surface-empty">
          {{ t("common.loadFailed") }}
        </p>
        <p v-else-if="!snapshots.data.value?.length" class="surface-empty">
          {{ t("mcpService.emptyVersionHistory") }}
        </p>
        <template v-else>
          <table class="summary-table">
            <colgroup>
              <col style="width: 26%" />
              <col />
              <col style="width: 20%" />
              <col style="width: 14%" />
            </colgroup>
            <thead>
              <tr>
                <th scope="col">{{ t("mcpService.versionNumber") }}</th>
                <th scope="col">{{ t("mcpService.releaseNote") }}</th>
                <th scope="col" class="is-num">{{ t("mcpService.release.publishedAt") }}</th>
                <th scope="col" class="is-num">{{ t("mcpService.release.actions") }}</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="snapshot in snapshots.data.value" :key="snapshot.id">
                <td>
                  <span class="version-cell">
                    v{{ snapshot.version_number }}
                    <StatusBadge
                      v-if="snapshot.version_number === activeVersion"
                      dot
                      tone="success"
                    >
                      {{ t("mcpService.activeTag") }}
                    </StatusBadge>
                  </span>
                </td>
                <td :title="snapshot.release_note" :class="{ 'is-muted': !snapshot.release_note }">
                  {{ snapshot.release_note || "—" }}
                </td>
                <td class="is-num">{{ relativeDay(snapshot.created_at) }}</td>
                <td class="is-num">
                  <span v-if="snapshot.version_number === activeVersion" class="is-muted">—</span>
                  <el-button
                    v-else
                    link
                    type="primary"
                    :loading="rollingBack === snapshot.version_number"
                    :disabled="rollingBack !== null || publishing"
                    @click="rollback(snapshot)"
                  >
                    {{ t("common.rollback") }}
                  </el-button>
                </td>
              </tr>
            </tbody>
          </table>
          <p class="surface-note">{{ t("mcpService.release.rollbackNote") }}</p>
        </template>
      </section>
    </div>

    <div class="release-column">
      <section class="work-surface" aria-labelledby="release-check">
        <div class="surface-header check-header">
          <div>
            <h2 id="release-check">{{ t("mcpService.release.checkTitle") }}</h2>
            <p>{{ t("mcpService.release.checkSubtitle") }}</p>
          </div>
          <StatusBadge v-if="check.data.value && blocked" tone="danger">
            {{ t("mcpService.release.blockers", { count: blockers }) }}
          </StatusBadge>
          <StatusBadge v-else-if="check.data.value" tone="success">
            {{ t("mcpService.release.ready") }}
          </StatusBadge>
        </div>

        <div v-if="check.isPending.value" v-loading="true" class="surface-placeholder" />
        <p v-else-if="check.isError.value" class="surface-empty">
          {{ t("mcpService.release.checkFailed") }}
        </p>
        <ul v-else class="check-list">
          <li v-for="row in check.data.value!.rows" :key="row.key" class="check-row">
            <div class="check-row-head">
              <span>{{ t(`mcpService.release.rows.${row.key}`) }}</span>
              <StatusBadge :tone="rowBadge(row).tone">{{ rowBadge(row).text }}</StatusBadge>
            </div>
            <ul v-if="row.lines.length" class="check-lines">
              <li v-for="line in row.lines" :key="`${line.code}-${line.blocking}-${line.message}`">
                <span :class="{ 'is-blocking': line.blocking }">{{ lineText(line) }}</span>
                <RouterLink v-if="lineLink(line)" :to="lineLink(line)!" class="check-fix">
                  {{ t("mcpService.release.fix") }}
                </RouterLink>
              </li>
            </ul>
          </li>
        </ul>

        <div v-if="runTotals" class="run-summary" role="status">
          <p>
            {{
              t("mcpService.release.runSummary", {
                total: runTotals.total,
                pass: runTotals.pass,
                fail: runTotals.fail,
              })
            }}
          </p>
          <ul v-if="runTotals.failures.length" class="check-lines">
            <li v-for="failure in runTotals.failures.slice(0, 5)" :key="failure.case_id">
              <span class="is-blocking" :title="failure.message">
                {{ failure.case_name }}{{ failure.message ? ` · ${failure.message}` : "" }}
              </span>
            </li>
          </ul>
        </div>

        <div v-if="subjectIds.length" class="check-footer">
          <RouterLink v-if="validationLink" :to="validationLink" class="surface-link">
            {{ t("mcpService.release.validationDetail") }}
            <ChevronRight :size="15" :stroke-width="1.75" aria-hidden="true" />
          </RouterLink>
          <el-button
            round
            :type="blocked ? 'primary' : 'default'"
            :icon="RotateCw"
            :loading="validating"
            :disabled="check.isPending.value"
            @click="revalidate"
          >
            {{ t("mcpService.release.revalidate") }}
          </el-button>
        </div>
        <p v-if="blocked && activeVersion" class="surface-note">
          {{ t("mcpService.release.draftOnly", { version: activeVersion }) }}
        </p>
      </section>

      <section class="work-surface" aria-labelledby="release-access">
        <div class="surface-header">
          <h2 id="release-access">{{ t("mcpService.release.accessTitle") }}</h2>
        </div>
        <dl class="access-list">
          <div>
            <dt>{{ t("mcpService.release.status") }}</dt>
            <dd>
              <StatusBadge dot :tone="statusTone">{{ statusLabel }}</StatusBadge>
            </dd>
          </div>
          <div>
            <dt>{{ t("mcpService.release.endpoint") }}</dt>
            <dd>
              <span class="endpoint" :title="service?.endpoint_path">
                POST {{ service?.endpoint_path || "—" }}
              </span>
              <CopyButton
                v-if="service?.status === 'PUBLISHED' && service.endpoint_path"
                :text="service.endpoint_path"
                :label="t('mcpService.accessConfig.copyEndpoint')"
              />
            </dd>
          </div>
        </dl>
        <RouterLink :to="servicePath" class="surface-link">
          {{ t("mcpService.release.clientConfig") }}
          <ChevronRight :size="15" :stroke-width="1.75" aria-hidden="true" />
        </RouterLink>
      </section>
    </div>
  </div>
</template>

<style scoped>
.release-grid {
  display: grid;
  grid-template-columns: minmax(0, 2fr) minmax(0, 1fr);
  align-items: start;
  gap: 24px;
}

.release-column {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 24px;
}

.surface-aside {
  flex: none;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}

.surface-placeholder {
  min-height: 96px;
}

.surface-empty {
  margin: 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-body);
  line-height: 1.5;
}

.release-note {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.release-note > span {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}

.release-footer,
.check-footer {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.release-hint {
  display: inline-flex;
  min-width: 0;
  align-items: center;
  gap: 8px;
  color: var(--ink-secondary);
  font-size: var(--font-size-body);
}

.hint-dot {
  width: 8px;
  height: 8px;
  flex: none;
  border-radius: 50%;
  background: var(--ink-muted);
}

.hint-dot[data-tone="success"] {
  background: var(--status-success-dot);
}

.hint-dot[data-tone="warning"] {
  background: var(--status-warning-dot);
}

.version-cell {
  display: inline-flex;
  align-items: center;
  gap: 12px;
}

.check-header {
  align-items: flex-start;
}

.check-list {
  display: flex;
  flex-direction: column;
  margin: 0;
  padding: 0;
  list-style: none;
}

.check-row {
  padding: 10px 0;
}

.check-row + .check-row {
  border-top: 1px solid var(--stroke-default);
}

.check-row-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  color: var(--ink-primary);
  font-size: var(--font-size-body);
}

.check-lines {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin: 8px 0 0;
  padding: 0 0 0 12px;
  list-style: none;
}

.check-lines li {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.5;
}

.check-lines .is-blocking {
  color: var(--status-danger);
}

.check-fix {
  flex: none;
  color: var(--brand-link);
}

.run-summary {
  display: flex;
  flex-direction: column;
  padding-top: 12px;
  border-top: 1px solid var(--stroke-default);
}

.run-summary p {
  margin: 0;
  color: var(--ink-primary);
  font-size: var(--font-size-body);
}

.run-summary .check-lines li span {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.surface-link {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  color: var(--brand-link);
  font-size: var(--font-size-body);
  text-decoration: none;
}

.surface-link:hover,
.check-fix:hover {
  text-decoration: underline;
}

.access-list {
  display: flex;
  flex-direction: column;
  margin: 0;
}

.access-list > div {
  display: grid;
  min-height: var(--list-row-height);
  grid-template-columns: 64px minmax(0, 1fr);
  align-items: center;
  gap: 12px;
  border-bottom: 1px solid var(--stroke-default);
}

.access-list dt {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}

.access-list dd {
  display: flex;
  min-width: 0;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin: 0;
}

.endpoint {
  overflow: hidden;
  color: var(--ink-primary);
  font-family: var(--font-mono);
  font-size: var(--font-size-support);
  text-overflow: ellipsis;
  white-space: nowrap;
}

@media (width < 1024px) {
  .release-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
