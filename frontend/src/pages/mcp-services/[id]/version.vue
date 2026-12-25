<script setup lang="ts">
import {
  computed,
  nextTick,
  onBeforeUnmount,
  onScopeDispose,
  ref,
  watch,
  type ComponentPublicInstance,
} from "vue";
import { useElementSize } from "@vueuse/core";
import { mcpDirectoryLocation } from "~/utils/mcp-directory";
import { useRoute } from "vue-router";
import { useQuery, useQueryClient } from "@tanstack/vue-query";
import McpReleaseHistory from "~/components/mcp-service/McpReleaseHistory.vue";
import { ElMessage, ElMessageBox } from "element-plus";
import { useI18n } from "vue-i18n";
import { ChevronRight, RotateCw } from "@lucide/vue";
import { notifyError } from "~/api/http";
import McpReleasePreflight from "~/components/mcp-service/McpReleasePreflight.vue";
import {
  getMcpServiceSnapshots,
  publishMcpService,
  type McpServiceDiffVO,
  type McpServiceVO,
} from "~/api/mcp-service";
import { mcpReleaseKeys } from "~/api/query-keys";
import type { StatusTone } from "~/components/common/StatusBadge.vue";
import { focusMcpOverviewDestination } from "~/components/mcp-service/mcp-overview-destinations";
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
const route = useRoute();
watch(
  () => route.hash,
  async (hash) => {
    await nextTick();
    focusMcpOverviewDestination(hash, ["check", "history"]);
  },
  { immediate: true, flush: "post" },
);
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

type ReleaseCardKey = "preflight" | "changes" | "history" | "access";
type ReleaseSide = "left" | "right";
const RELEASE_CARD_ORDER: ReleaseCardKey[] = ["preflight", "changes", "history", "access"];
const RELEASE_COLUMN_GAP = 16;
const RELEASE_COLLAPSE = 900;

// The cards keep their natural height. Once the data is settled, the board measures each card
// and distributes them between two equal columns so both columns end on nearly the same edge.
const board = ref<HTMLElement | null>(null);
const { width: boardWidth } = useElementSize(board);
const singleColumn = computed(() => boardWidth.value > 0 && boardWidth.value < RELEASE_COLLAPSE);
const placement = ref<Partial<Record<ReleaseCardKey, ReleaseSide>> | null>(null);
const boardHeight = ref<number | null>(null);
const cardHeights: Partial<Record<ReleaseCardKey, number>> = {};
const cardEls = new Map<ReleaseCardKey, HTMLElement>();
let cardObserver: ResizeObserver | undefined;
let layoutFrame: number | undefined;

const layoutSettled = computed(
  () =>
    !check.isPending.value &&
    !check.isFetching.value &&
    !snapshots.isPending.value &&
    !snapshots.isFetching.value &&
    !access.isPending.value &&
    !access.isFetching.value &&
    (props.diff !== null || props.diffFailed),
);

function columnHeight(keys: ReleaseCardKey[]) {
  const heights = keys.map((key) => cardHeights[key]);
  if (heights.some((height) => height === undefined)) return undefined;
  return (
    heights.reduce<number>((sum, height) => sum + height!, 0) +
    RELEASE_COLUMN_GAP * (keys.length - 1)
  );
}

function sideScore(left: ReleaseCardKey[]) {
  const has = (key: ReleaseCardKey) => left.includes(key);
  return (
    (has("preflight") ? 0 : 8) +
    (has("changes") ? 0 : 4) +
    (has("history") ? 2 : 0) +
    (has("access") ? 1 : 0)
  );
}

function clearPlacement() {
  if (placement.value !== null) placement.value = null;
  if (boardHeight.value !== null) boardHeight.value = null;
}

function balanceColumns() {
  if (singleColumn.value) {
    clearPlacement();
    return;
  }
  if (!layoutSettled.value) return;
  for (const [key, el] of cardEls) {
    const height = el.getBoundingClientRect().height;
    if (height > 0) cardHeights[key] = height;
  }
  let best:
    { diff: number; left: ReleaseCardKey[]; right: ReleaseCardKey[]; height: number } | undefined;
  const full = 1 << RELEASE_CARD_ORDER.length;
  for (let mask = 1; mask < full - 1; mask++) {
    const left = RELEASE_CARD_ORDER.filter((_, index) => mask & (1 << index));
    const right = RELEASE_CARD_ORDER.filter((_, index) => !(mask & (1 << index)));
    const leftHeight = columnHeight(left);
    const rightHeight = columnHeight(right);
    if (leftHeight === undefined || rightHeight === undefined) return;
    const diff = Math.abs(leftHeight - rightHeight);
    if (
      !best ||
      diff < best.diff - 0.01 ||
      (Math.abs(diff - best.diff) <= 0.01 && sideScore(left) < sideScore(best.left))
    ) {
      best = { diff, left, right, height: Math.max(leftHeight, rightHeight) };
    }
  }
  if (!best) return;
  const next: Partial<Record<ReleaseCardKey, ReleaseSide>> = {};
  for (const key of best.left) next[key] = "left";
  for (const key of best.right) next[key] = "right";
  const nextHeight = Math.ceil(best.height) + 1;
  if (RELEASE_CARD_ORDER.some((key) => placement.value?.[key] !== next[key])) {
    placement.value = next;
  }
  if (boardHeight.value !== nextHeight) boardHeight.value = nextHeight;
}

function scheduleBalance() {
  if (layoutFrame !== undefined) return;
  layoutFrame = requestAnimationFrame(() => {
    layoutFrame = undefined;
    balanceColumns();
  });
}

function setCardElement(key: ReleaseCardKey, target: Element | ComponentPublicInstance | null) {
  const el = target instanceof HTMLElement ? target : null;
  const previous = cardEls.get(key);
  if (previous === el) return;
  if (previous) cardObserver?.unobserve(previous);
  if (!el) {
    cardEls.delete(key);
    return;
  }
  cardEls.set(key, el);
  if (!cardObserver && typeof ResizeObserver !== "undefined") {
    cardObserver = new ResizeObserver(() => scheduleBalance());
  }
  cardObserver?.observe(el);
  scheduleBalance();
}

watch([layoutSettled, singleColumn], () => {
  if (singleColumn.value) clearPlacement();
  scheduleBalance();
});

onBeforeUnmount(() => {
  if (layoutFrame !== undefined) cancelAnimationFrame(layoutFrame);
  cardObserver?.disconnect();
  cardObserver = undefined;
  cardEls.clear();
});

const boardStyle = computed(() =>
  !singleColumn.value && placement.value && boardHeight.value !== null
    ? { height: `${boardHeight.value}px` }
    : undefined,
);
const cardOrder = (key: ReleaseCardKey) =>
  (placement.value?.[key] === "left" ? 0 : 10) + RELEASE_CARD_ORDER.indexOf(key);
const cardStyle = (key: ReleaseCardKey) =>
  singleColumn.value || !placement.value ? undefined : { order: cardOrder(key) };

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
  change.tab && change.kind !== "deleted"
    ? mcpDirectoryLocation(route.query, `${servicePath.value}/${change.tab}`)
    : undefined;

const releaseNote = ref("");
const publishing = ref(false);

// The parent's refresh also reloads the workbench and subject impact tabs.
async function afterRelease() {
  emit("refresh");
  await queryClient.invalidateQueries({ queryKey: mcpReleaseKeys.all });
}

async function publish() {
  if (!canPublish.value || publishing.value) return;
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
  if (!canPublish.value || props.serviceId !== target || publishing.value) return;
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
  <div
    ref="board"
    class="release-board"
    :class="{ 'is-single': singleColumn, 'is-balanced': !singleColumn && placement }"
    :style="boardStyle"
  >
    <div
      :ref="(el) => setCardElement('preflight', el)"
      class="release-card"
      data-release-card="preflight"
      :style="cardStyle('preflight')"
    >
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
    </div>
    <div
      :ref="(el) => setCardElement('changes', el)"
      class="release-card"
      data-release-card="changes"
      :style="cardStyle('changes')"
    >
      <WorkSurface density="compact" :title="t('mcpService.release.changesTitle')">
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

        <label v-if="editable && diff?.has_changes && !diffFailed" class="release-note">
          <span>{{ t("mcpService.releaseNote") }}</span>
          <el-input
            v-model="releaseNote"
            type="textarea"
            :autosize="{ minRows: 2, maxRows: 5 }"
            maxlength="500"
            show-word-limit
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
            :type="blocked ? 'default' : 'primary'"
            :loading="publishing"
            :disabled="!canPublish"
            @click="publish"
          >
            {{ t("mcpService.release.publishNew") }}
          </el-button>
        </div>
      </WorkSurface>
    </div>

    <div
      :ref="(el) => setCardElement('history', el)"
      class="release-card"
      data-release-card="history"
      :style="cardStyle('history')"
    >
      <McpReleaseHistory
        :service-id="serviceId"
        :service="service"
        :editable="editable"
        :snapshots="snapshots.data.value ?? []"
        :loading="snapshots.isPending.value"
        :load-failed="snapshots.isError.value"
        :publishing="publishing"
        @restored="afterRelease"
        @refreshed="emit('refresh')"
      />
    </div>

    <div
      :ref="(el) => setCardElement('access', el)"
      class="release-card"
      data-release-card="access"
      :style="cardStyle('access')"
    >
      <WorkSurface density="compact" :title="t('mcpService.release.accessTitle')">
        <dl class="access-list">
          <div>
            <dt>{{ t("mcpService.release.status") }}</dt>
            <dd>
              <StatusBadge :tone="statusTone">{{ statusLabel }}</StatusBadge>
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
        <RouterLink
          :to="mcpDirectoryLocation(route.query, servicePath + '/connect')"
          class="surface-link"
        >
          {{ t("mcpService.release.clientConfig") }}
          <ChevronRight :size="15" :stroke-width="1.75" aria-hidden="true" />
        </RouterLink>
      </WorkSurface>
    </div>
  </div>
</template>

<style scoped>
.release-board {
  display: grid;
  min-width: 0;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  align-items: start;
  gap: 16px;
}

.release-board.is-single {
  display: flex;
  flex-direction: column;
}

/* Balanced columns: cards flow down the first column, then wrap into the second. */
.release-board.is-balanced {
  display: flex;
  flex-direction: column;
  flex-wrap: wrap;
  align-content: flex-start;
  align-items: flex-start;
}

.release-card {
  min-width: 0;
}

.release-board.is-single > .release-card {
  width: 100%;
}

.release-board.is-balanced > .release-card {
  flex: none;
  width: calc((100% - 16px) / 2);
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

.diff-failed,
.release-footer {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.release-footer {
  padding-top: 12px;
  border-top: 1px solid var(--stroke-default);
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

.access-list > div:last-child {
  border-bottom: 0;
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
  min-width: 0;
  padding: 2px 8px;
  overflow: hidden;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
  color: var(--ink-primary);
  font-family: var(--font-mono);
  font-size: var(--font-size-support);
  text-overflow: ellipsis;
  white-space: nowrap;
}
</style>
