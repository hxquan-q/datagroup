<route lang="yaml">
meta:
  admin: true
</route>

<script setup lang="ts">
import {
  computed,
  nextTick,
  onBeforeUnmount,
  onMounted,
  onScopeDispose,
  reactive,
  ref,
  watch,
  type ComponentPublicInstance,
} from "vue";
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
import { MCP_RELEASE_QUALITY_ANCHOR } from "~/components/mcp-service/mcp-release-quality-route";
import {
  RELEASE_CARD_ORDER,
  RELEASE_COLLAPSE,
  chooseReleaseLayout,
  refitReleaseLayout,
  type ReleaseCardHeights,
  type ReleaseCardKey,
} from "~/components/mcp-service/releaseLayout";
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

// The board uses CSS multi-column layout. The browser decides the column break in the same layout
// pass as any width or content change, so no container height or per-frame measurement can fall
// behind. The script picks the DOM order from the measured card heights (left column cards, then
// right column cards) and lets the last card of the shorter column take the leftover space at its
// bottom. While a request is in flight after the first arrangement, the order stays as it is and
// only the bottom stretch follows the measured heights; crossing the single-column breakpoint
// always reapplies the layout for the new column count.
const board = ref<HTMLElement | null>(null);
const boardReady = ref(false);
const cardsMounted = ref(false);
const singleColumn = ref(false);
const orderedKeys = ref<ReleaseCardKey[]>([...RELEASE_CARD_ORDER]);
const cardNatural = reactive<ReleaseCardHeights>({
  preflight: 0,
  changes: 0,
  history: 0,
  access: 0,
});
const stretchKey = ref<ReleaseCardKey | null>(null);
const stretchPx = ref(0);
const cardEls = new Map<ReleaseCardKey, HTMLElement>();
let cardObserver: ResizeObserver | undefined;
let boardObserver: MutationObserver | undefined;
let disposed = false;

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

/* Natural height from the card's content, independent of any stretch applied to its bottom. */
function naturalCardHeight(card: HTMLElement) {
  const root = card.firstElementChild;
  if (!(root instanceof HTMLElement)) return card.getBoundingClientRect().height;
  const rootRect = root.getBoundingClientRect();
  const rootStyle = getComputedStyle(root);
  const bottomInset =
    (parseFloat(rootStyle.paddingBottom) || 0) + (parseFloat(rootStyle.borderBottomWidth) || 0);
  const last = root.lastElementChild;
  if (!last) return rootRect.height;
  const lastRect = last.getBoundingClientRect();
  const marginBottom = parseFloat(getComputedStyle(last).marginBottom) || 0;
  return lastRect.bottom + marginBottom - rootRect.top + bottomInset;
}

interface SavedFocus {
  element: HTMLElement;
  selection?: { start: number | null; end: number | null };
}

function captureBoardFocus(): SavedFocus | undefined {
  const active = document.activeElement;
  if (!(active instanceof HTMLElement) || !board.value?.contains(active)) return undefined;
  if (active instanceof HTMLInputElement || active instanceof HTMLTextAreaElement) {
    return {
      element: active,
      selection: { start: active.selectionStart, end: active.selectionEnd },
    };
  }
  return { element: active };
}

function restoreBoardFocus(saved: SavedFocus) {
  void nextTick(() => {
    if (!saved.element.isConnected) return;
    if (document.activeElement !== saved.element) saved.element.focus({ preventScroll: true });
    const element = saved.element;
    if (
      saved.selection &&
      document.activeElement === element &&
      (element instanceof HTMLInputElement || element instanceof HTMLTextAreaElement)
    ) {
      element.setSelectionRange(saved.selection.start, saved.selection.end);
    }
  });
}

function applyMeasuredLayout(reorder: boolean) {
  if (disposed || !cardsMounted.value) return;
  const heights = {} as ReleaseCardHeights;
  for (const key of RELEASE_CARD_ORDER) {
    const card = cardEls.get(key);
    if (!card) return;
    heights[key] = naturalCardHeight(card);
  }
  const width = board.value?.getBoundingClientRect().width ?? 0;
  const single = width < RELEASE_COLLAPSE;
  if (single !== singleColumn.value) singleColumn.value = single;
  // A refresh keeps the current card order; a settled measurement or a breakpoint crossing picks
  // a new order.
  const next = reorder
    ? chooseReleaseLayout(heights, single)
    : refitReleaseLayout(heights, orderedKeys.value, single);
  const orderChanged = next.order.some((key, index) => orderedKeys.value[index] !== key);
  const savedFocus = orderChanged ? captureBoardFocus() : undefined;
  for (const key of RELEASE_CARD_ORDER) cardNatural[key] = heights[key];
  if (orderChanged) orderedKeys.value = next.order;
  stretchKey.value = next.stretchKey;
  stretchPx.value = next.stretchPx;
  if (savedFocus) restoreBoardFocus(savedFocus);
  boardReady.value = true;
}

function updateLayout() {
  if (disposed) return;
  const boardEl = board.value;
  if (!boardEl) return;
  const width = boardEl.getBoundingClientRect().width;
  if (width <= 0) return;
  const single = width < RELEASE_COLLAPSE;
  const breakpointChanged = single !== singleColumn.value;
  if (breakpointChanged) singleColumn.value = single;
  if (!cardsMounted.value) {
    if (!layoutSettled.value) return;
    cardsMounted.value = true;
    void nextTick(() => applyMeasuredLayout(true));
    return;
  }
  applyMeasuredLayout(layoutSettled.value || breakpointChanged);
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
  cardObserver?.observe(el);
}

watch(
  layoutSettled,
  (settled) => {
    if (settled) updateLayout();
  },
  { flush: "post" },
);

// The history card renders once the layout settles, so a deep link that arrived while the
// page loaded focuses its heading then.
watch(
  boardReady,
  async (ready) => {
    if (!ready) return;
    await nextTick();
    if (route.hash === MCP_RELEASE_QUALITY_ANCHOR && route.query.mcp_release_subject) return;
    focusMcpOverviewDestination(route.hash, ["check", "history"]);
  },
  { flush: "post" },
);

onMounted(() => {
  cardObserver = new ResizeObserver(() => updateLayout());
  // Content changes inside the board refit the bottom stretch in the microtask after the DOM
  // update, before the next frame is painted.
  boardObserver = new MutationObserver(() => updateLayout());
  if (board.value) {
    cardObserver.observe(board.value);
    boardObserver.observe(board.value, {
      subtree: true,
      childList: true,
      characterData: true,
      attributes: true,
      attributeFilter: ["style", "class"],
    });
  }
  for (const el of cardEls.values()) cardObserver.observe(el);
  updateLayout();
});

onBeforeUnmount(() => {
  disposed = true;
  cardObserver?.disconnect();
  cardObserver = undefined;
  boardObserver?.disconnect();
  boardObserver = undefined;
  cardEls.clear();
});

const visibleKeys = computed<ReleaseCardKey[]>(() =>
  cardsMounted.value ? orderedKeys.value : ["preflight"],
);

const cardStyle = (key: ReleaseCardKey) => {
  if (stretchKey.value !== key || stretchPx.value <= 0) return undefined;
  const minHeight = Math.ceil((cardNatural[key] + stretchPx.value) * 100) / 100;
  return { minHeight: `${minHeight}px` };
};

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
  <div class="release-board-shell">
    <div
      ref="board"
      class="release-board"
      :class="{
        'is-ready': boardReady,
        'is-single': boardReady && singleColumn,
        'is-balanced': boardReady && !singleColumn,
      }"
    >
      <div
        v-for="key in visibleKeys"
        :key="key"
        class="release-cell"
        :class="{ 'is-pending': !boardReady && key !== 'preflight' }"
        :data-release-cell="key"
      >
        <div
          :ref="(el) => setCardElement(key, el)"
          class="release-card"
          :data-release-card="key"
          :style="cardStyle(key)"
        >
          <McpReleasePreflight
            v-if="key === 'preflight'"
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
          <WorkSurface
            v-else-if="key === 'changes'"
            density="compact"
            :title="t('mcpService.release.changesTitle')"
          >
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
                :autosize="{ minRows: 2, maxRows: 4 }"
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
          <McpReleaseHistory
            v-else-if="key === 'history'"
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
          <WorkSurface v-else density="compact" :title="t('mcpService.release.accessTitle')">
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
    </div>
  </div>
</template>

<style scoped>
.release-board-shell {
  min-width: 0;
  container-type: inline-size;
}

.release-board {
  column-count: 2;
  column-gap: 16px;
  column-fill: balance;
}

/* Below the single-column breakpoint the browser collapses the columns in the same layout pass
   as the width change. The script matches its card order to the same 900px threshold. */
@container (width < 900px) {
  .release-board {
    column-count: 1;
  }
}

.release-board:not(.is-ready) .release-cell.is-pending {
  opacity: 0;
}

.release-cell {
  min-width: 0;
  padding-bottom: 16px;
  break-inside: avoid;
}

.release-card {
  display: flex;
  min-width: 0;
  flex-direction: column;
}

.release-card > :deep(*) {
  flex: 1 1 auto;
  min-width: 0;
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
