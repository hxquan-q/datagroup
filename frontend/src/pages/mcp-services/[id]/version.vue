<script setup lang="ts">
import { computed, onScopeDispose, ref, watch } from "vue";
import { useQuery, useQueryClient } from "@tanstack/vue-query";
import { ElMessage, ElMessageBox } from "element-plus";
import { useI18n } from "vue-i18n";
import { ChevronRight, RotateCw } from "@lucide/vue";
import { notifyError } from "~/api/http";
import McpReleasePreflight from "~/components/mcp-service/McpReleasePreflight.vue";
import {
  getMcpServiceSnapshots,
  publishMcpService,
  rollbackMcpService,
  type McpServiceDiffVO,
  type McpServiceSnapshotVO,
  type McpServiceVO,
} from "~/api/mcp-service";
import { mcpReleaseKeys } from "~/api/query-keys";
import type { StatusTone } from "~/components/common/StatusBadge.vue";
import { useRelativeDay } from "~/composables/datetime";
import { useMcpServiceEditAccess } from "~/composables/useMcpServiceEditAccess";
import {
  buildDraftChanges,
  loadServiceReleaseCheck,
  retryMissingServiceReleaseSubjects,
  type ServiceReleaseCheck,
  type ServiceReleaseProgress,
  type DraftChange,
} from "~/composables/useServiceRelease";

defineOptions({ inheritAttrs: false });
const props = defineProps<{
  serviceId: string;
  service: McpServiceVO | null;
  diff: McpServiceDiffVO | null;
  diffFailed: boolean;
}>();
const emit = defineEmits<{ refresh: [] }>();

const { t } = useI18n();
const relativeDay = useRelativeDay();
const queryClient = useQueryClient();
const servicePath = computed(() => `/mcp-services/${encodeURIComponent(props.serviceId)}`);

const readProgress = ref<ServiceReleaseProgress>();
let progressOwner: symbol | undefined;
async function withReadProgress<T>(
  signal: AbortSignal,
  perform: (update: (progress: ServiceReleaseProgress) => void) => Promise<T>,
) {
  const token = Symbol();
  progressOwner = token;
  readProgress.value = undefined;
  try {
    return await perform((progress) => {
      if (!signal.aborted && progressOwner === token) readProgress.value = progress;
    });
  } finally {
    if (progressOwner === token) {
      progressOwner = undefined;
      readProgress.value = undefined;
    }
  }
}
// The gate reads subject drafts edited on other pages, so every visit re-checks without
// showing the previous visit's result while the new check runs.
const check = useQuery({
  queryKey: computed(() => mcpReleaseKeys.check(props.serviceId)),
  queryFn: ({ signal, queryKey: [, , id] }) =>
    withReadProgress(signal, (update) => loadServiceReleaseCheck(id, signal, update)),
  staleTime: 0,
  gcTime: 0,
  meta: { inlineError: true },
});
const { query: access, editable } = useMcpServiceEditAccess(() => props.serviceId);

const retryingSubjects = ref(false);
const requiresFullRefresh = ref(false);
let retryRequest: AbortController | undefined;

function stopScopedRetry() {
  retryRequest?.abort();
  retryRequest = undefined;
  retryingSubjects.value = false;
}
onScopeDispose(stopScopedRetry);
watch(
  () => props.serviceId,
  () => {
    stopScopedRetry();
    requiresFullRefresh.value = false;
  },
);
watch(
  check.isFetching,
  (fetching) => {
    if (fetching) stopScopedRetry();
  },
  { flush: "sync" },
);

async function refreshPreflight() {
  stopScopedRetry();
  const target = props.serviceId;
  const [result] = await Promise.all([check.refetch(), access.refetch()]);
  if (props.serviceId === target && result.isSuccess && result.data.complete) {
    requiresFullRefresh.value = false;
  }
}

async function retryFailedSubjects() {
  const target = props.serviceId;
  const key = mcpReleaseKeys.check(target);
  // Compare raw cache snapshots. The Vue query observer exposes readonly proxies.
  const report = queryClient.getQueryData<ServiceReleaseCheck>(key);
  if (
    !report ||
    report.complete ||
    !check.isSuccess.value ||
    check.isFetching.value ||
    retryRequest
  )
    return;
  const request = new AbortController();
  retryRequest = request;
  retryingSubjects.value = true;
  try {
    const refreshed = await withReadProgress(request.signal, (update) =>
      retryMissingServiceReleaseSubjects(report, request.signal, update),
    );
    if (
      request.signal.aborted ||
      retryRequest !== request ||
      props.serviceId !== target ||
      check.isFetching.value ||
      queryClient.getQueryData(key) !== report
    )
      return;
    // A mixture of earlier and newly retried results is useful, but is not a complete refresh.
    requiresFullRefresh.value = true;
    queryClient.setQueryData<ServiceReleaseCheck>(key, refreshed);
  } catch (error) {
    if (!request.signal.aborted) notifyError(error, t("common.operationFailed"));
  } finally {
    if (retryRequest === request) {
      retryRequest = undefined;
      retryingSubjects.value = false;
    }
  }
}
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
// An unavailable, in-progress or incomplete report cannot authorize publishing.
const canPublish = computed(
  () =>
    editable.value &&
    !!props.diff?.has_changes &&
    !props.diffFailed &&
    check.isSuccess.value &&
    !check.isFetching.value &&
    !retryingSubjects.value &&
    !requiresFullRefresh.value &&
    check.data.value?.complete === true &&
    !blocked.value,
);

const hint = computed<{ tone: StatusTone; text: string }>(() => {
  if (access.isPending.value || access.isFetching.value)
    return { tone: "neutral", text: t("mcpService.release.workbench.checkingAccess") };
  if (!editable.value) return { tone: "neutral", text: t("mcpService.release.workbench.noEdit") };
  if (check.isPending.value || check.isFetching.value)
    return { tone: "neutral", text: t("mcpService.release.workbench.checking") };
  if (retryingSubjects.value)
    return { tone: "neutral", text: t("mcpService.release.workbench.retryingFailed") };
  if (requiresFullRefresh.value && check.data.value?.complete)
    return { tone: "warning", text: t("mcpService.release.workbench.retrySucceeded") };
  if (check.isError.value || !check.data.value?.complete)
    return { tone: "warning", text: t("mcpService.release.workbench.hintPartial") };
  if (blocked.value) return { tone: "warning", text: t("mcpService.release.hintBlocked") };
  if (props.diffFailed) return { tone: "neutral", text: t("mcpService.release.hintDiffFailed") };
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

// The parent's refresh also reloads the workbench and subject impact tabs.
async function afterRelease() {
  emit("refresh");
  await queryClient.invalidateQueries({ queryKey: mcpReleaseKeys.all });
}

async function publish() {
  if (!canPublish.value || publishing.value || rollingBack.value !== null) return;
  const target = props.serviceId;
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
  if (
    !canPublish.value ||
    props.serviceId !== target ||
    publishing.value ||
    rollingBack.value !== null
  )
    return;
  publishing.value = true;
  try {
    await publishMcpService(target, { release_note: releaseNote.value.trim() });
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
  if (!editable.value || publishing.value || rollingBack.value !== null) return;
  const target = props.serviceId;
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
  if (
    !editable.value ||
    props.serviceId !== target ||
    publishing.value ||
    rollingBack.value !== null
  )
    return;
  rollingBack.value = snapshot.version_number;
  try {
    await rollbackMcpService(target, { target_version_number: snapshot.version_number });
    ElMessage.success(t("mcpService.rollbackSuccess"));
    await afterRelease();
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    rollingBack.value = null;
  }
}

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
  <WorkspaceColumns :columns="['minmax(0, 1.75fr)', 'minmax(0, 1fr)']" :collapse="900">
    <McpReleasePreflight
      :service-id="serviceId"
      :report="check.data.value"
      :pending="check.isPending.value"
      :checking="check.isFetching.value"
      :failed="check.isError.value"
      :active-version="activeVersion"
      :retrying-subjects="retryingSubjects"
      :read-progress="readProgress"
      :requires-full-refresh="requiresFullRefresh"
      @refresh="refreshPreflight"
      @retry-failed="retryFailedSubjects"
    />
    <WorkSurface :title="t('mcpService.release.changesTitle')">
      <template #actions>
        <span class="surface-aside">
          {{
            activeVersion
              ? t("mcpService.release.compareWith", { version: activeVersion })
              : t("mcpService.release.firstRelease")
          }}
        </span>
      </template>

      <div v-if="diffFailed" class="diff-failed">
        <p class="surface-empty">{{ t("common.loadFailed") }}</p>
        <el-button round :icon="RotateCw" @click="emit('refresh')">
          {{ t("common.refresh") }}
        </el-button>
      </div>
      <div v-else-if="!diff" v-loading="true" class="surface-placeholder" />
      <table v-else-if="changes.length" class="summary-table">
        <colgroup>
          <col class="w-[24%]" />
          <col />
          <col class="w-[25%]" />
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

      <label v-if="editable" class="release-note">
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
          v-if="editable"
          round
          :type="blocked ? 'default' : 'primary'"
          :loading="publishing"
          :disabled="!canPublish"
          @click="publish"
        >
          {{ t("mcpService.release.publishNew") }}
        </el-button>
      </div>
    </WorkSurface>

    <WorkSurface :title="t('mcpService.release.historyTitle')">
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
            <col class="w-[26%]" />
            <col />
            <col class="w-[20%]" />
            <col class="w-[14%]" />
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
                  <StatusBadge v-if="snapshot.version_number === activeVersion" dot tone="success">
                    {{ t("mcpService.activeTag") }}
                  </StatusBadge>
                </span>
              </td>
              <td :title="snapshot.release_note" :class="{ 'is-muted': !snapshot.release_note }">
                {{ snapshot.release_note || "—" }}
              </td>
              <td class="is-num">{{ relativeDay(snapshot.created_at) }}</td>
              <td class="is-num">
                <span v-if="snapshot.version_number === activeVersion || !editable" class="is-muted"
                  >—</span
                >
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
    </WorkSurface>

    <WorkSurface :title="t('mcpService.release.accessTitle')">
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
    </WorkSurface>
  </WorkspaceColumns>
</template>

<style scoped>
.release-note {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.release-note > span {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}

.diff-failed,
.release-footer {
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

/* The version number and the smaller live tag share one text baseline. */
.version-cell {
  display: inline-flex;
  align-items: baseline;
  gap: 12px;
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
</style>
