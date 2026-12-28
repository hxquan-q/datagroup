<script setup lang="ts">
import { computed, nextTick, onMounted, ref, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import { useI18n } from "vue-i18n";
import { toast } from "vue-sonner";
import { useQuery, useQueryClient } from "@tanstack/vue-query";
import { useElementSize, useEventBus } from "@vueuse/core";
import {
  Dialog,
  DialogContent as ModalContent,
  DialogHeader,
  DialogTitle as ModalTitle,
  DialogDescription as ModalDescription,
  DialogFooter,
} from "~/components/ui/dialog";
import {
  Select,
  SelectContent,
  SelectTrigger,
  SelectItem,
  SelectValue,
} from "~/components/ui/select";
import { Skeleton } from "~/components/ui/skeleton";
import { Textarea } from "~/components/ui/textarea";
import { DialogContent, DialogDescription, DialogPortal, DialogRoot, DialogTitle } from "reka-ui";
import {
  BookOpen,
  LoaderCircle,
  ChevronLeft,
  ChevronRight,
  History,
  Paperclip,
  Pencil,
  Plus,
  RotateCcw,
  Settings,
  Sparkles,
  Trash2,
  X,
} from "@lucide/vue";
import {
  listAssistantCapabilities,
  listAssistantConversations,
  type AssistantProposal,
} from "~/api/assistantChat";
import { normalizeError, resolveErrorMessage } from "~/api/error";
import { allPages, notifyError } from "~/api/http";
import type { AssistantDraftItem, UnmatchedDictionaryRow } from "~/api/assistant";
import {
  assistantChatKeys,
  datasourceKeys,
  mcpDirectoryKeys,
  mcpQaLogKeys,
  mcpReleaseKeys,
  ontologyKeys,
  relationColumnKeys,
  subjectKeys,
  workbenchKeys,
} from "~/api/query-keys";
import { getSubject, listSubjects, type SubjectVO } from "~/api/subject";
import { getDataSource } from "~/api/datasource";
import { getMcpService } from "~/api/mcp-service";
import { getMetric } from "~/api/metric";
import { getTableInfo } from "~/api/tableinfo";
import { Suggestion } from "~/components/ai-elements/suggestion";
import { Button } from "~/components/ui/button";
import DictionaryUnmatchedRows from "~/components/subject/DictionaryUnmatchedRows.vue";
import { useDictionaryImport } from "~/components/subject/useDictionaryImport";
import ChatComposer from "~/components/chat/ChatComposer.vue";
import ChatTranscript from "~/components/chat/ChatTranscript.vue";
import { useAssistantChat } from "~/composables/useAssistantChat";
import {
  assistantDockLaunch,
  assistantWorkspaceChange,
  minDockWidth,
  type AssistantDockLaunchPayload,
} from "~/composables/useAssistantDock";
import { useTabWork } from "~/plugins/lazy-load";
import { useAuthStore } from "~/stores/auth";
import { assistantPage } from "./assistantRoute";
import AssistantProposalReview from "./AssistantProposalReview.vue";
import { dictionaryAfter, type ReviewProposal } from "./assistantDiff";
import { handleDockLaunch } from "./dockLaunch";
import { executeProposalBatch } from "./proposalBatch";

const { t } = useI18n();
const route = useRoute();
const router = useRouter();
const auth = useAuthStore();
const props = defineProps<{ mobile: boolean; width: number; maxWidth: number }>();
const open = defineModel<boolean>("open", { default: false });
const reading = defineModel<boolean>("reading", { default: false });
const emit = defineEmits<{ resize: [width: number] }>();
const page = computed(() => assistantPage(route.path, route.params, route.query));
const context = computed(() => page.value.context);
const subjectId = computed(() => context.value?.subject_id);
const metricId = computed(() => context.value?.metric_id);
const datasourceId = computed(() => context.value?.datasource_id);
const tableId = computed(() => context.value?.table_id);
const serviceId = computed(() => context.value?.mcp_service_id);
const { data: currentSubject } = useQuery({
  queryKey: computed(() => ["assistant-context-subject", subjectId.value]),
  enabled: computed(() => open.value && !!subjectId.value),
  queryFn: ({ signal }) => getSubject(subjectId.value!, signal),
});
const { data: metric } = useQuery({
  queryKey: computed(() => ["assistant-context-metric", metricId.value]),
  enabled: computed(() => open.value && !!metricId.value),
  retry: false,
  queryFn: ({ signal }) => getMetric(metricId.value!, signal),
});
const { data: table } = useQuery({
  queryKey: computed(() => [
    ...datasourceKeys.detail(datasourceId.value ?? ""),
    "table",
    tableId.value,
  ]),
  enabled: computed(() => open.value && !!datasourceId.value && !!tableId.value),
  queryFn: ({ signal }) => getTableInfo(datasourceId.value!, tableId.value!, signal),
});
const { data: dataSource } = useQuery({
  queryKey: computed(() => datasourceKeys.detail(datasourceId.value ?? "")),
  enabled: computed(() => open.value && !!datasourceId.value),
  queryFn: ({ signal }) => getDataSource(datasourceId.value!, signal),
});
const { data: service } = useQuery({
  queryKey: computed(() => ["assistant-context-service", serviceId.value]),
  enabled: computed(() => open.value && !!serviceId.value),
  queryFn: ({ signal }) => getMcpService(serviceId.value!, signal),
});
const chips = computed(() => [
  [
    "assistantChat.contextSubject",
    subjectId.value && (currentSubject.value?.name || subjectId.value),
  ],
  ["assistantChat.contextTable", table.value?.name || tableId.value],
  [
    "assistantChat.metric",
    (metricId.value &&
      (metric.value?.subject_id === subjectId.value ? metric.value?.name : undefined)) ||
      metricId.value,
  ],
  [
    "assistantChat.contextDatasource",
    datasourceId.value && (dataSource.value?.name || datasourceId.value),
  ],
  ["assistantChat.contextService", serviceId.value && (service.value?.name || serviceId.value)],
]);
const queryClient = useQueryClient();
const workspaceChanges = useEventBus(assistantWorkspaceChange);
const dockLaunches = useEventBus<AssistantDockLaunchPayload>(assistantDockLaunch);
const pendingLaunch = ref<AssistantDockLaunchPayload | null>(null);
const batchBusy = ref(false);
const prompts = computed(() =>
  page.value.kind === "general"
    ? ["platformSuggestion1", "platformSuggestion2", "platformSuggestion3"]
    : [`prompts.${page.value.kind}.first`, `prompts.${page.value.kind}.second`],
);
const showHistory = ref(false);
const readingId = "platform-assistant-conversation";
const conversationActive = computed(() => props.mobile || reading.value);
const readingToggle = ref<InstanceType<typeof Button>>();
const historyPanel = ref<HTMLElement>();
const historyPage = ref(0);
const { height: historyHeight } = useElementSize(historyPanel);
const historyPageSize = computed(() =>
  Math.min(10, Math.max(1, Math.floor((historyHeight.value - 62) / 40))),
);
const resizeDrag = ref<{ pointerId: number; x: number; width: number }>();

function beginResize(event: PointerEvent) {
  if (event.button !== 0 || resizeDrag.value) return;
  resizeDrag.value = { pointerId: event.pointerId, x: event.clientX, width: props.width };
  (event.currentTarget as HTMLElement).setPointerCapture(event.pointerId);
}

function moveResize(event: PointerEvent) {
  const drag = resizeDrag.value;
  if (drag?.pointerId === event.pointerId) emit("resize", drag.width + drag.x - event.clientX);
}

function endResize(event: PointerEvent) {
  if (resizeDrag.value?.pointerId === event.pointerId) resizeDrag.value = undefined;
}

function keyboardResize(event: KeyboardEvent) {
  const widths: Record<string, number> = {
    ArrowLeft: props.width + 16,
    ArrowRight: props.width - 16,
    Home: minDockWidth,
    End: props.maxWidth,
  };
  const width = widths[event.key];
  if (width === undefined) return;
  event.preventDefault();
  emit("resize", width);
}

const { data: capabilities } = useQuery({
  queryKey: computed(() => assistantChatKeys.capabilities(auth.user?.id, "platform")),
  queryFn: ({ signal }) => listAssistantCapabilities(signal, "platform"),
  enabled: computed(() => open.value && !!auth.user),
});

type HistoryState = { status: "loading" | "ready" } | { status: "failed"; message: string };
const historyState = ref<HistoryState>({ status: "loading" });
let historyRequest = 0;
const {
  activeTool,
  busy,
  composerRevision,
  conflicts,
  conversations,
  current,
  draft,
  inFlight,
  input,
  loading,
  notice,
  proposalBusy,
  rerunResults,
  rerunning,
  turns,
  decide,
  editConversation,
  newChat,
  resume,
  rerun,
  send,
  stop,
} = useAssistantChat({
  context: () => page.value.context,
  mode: "platform",
  historyChanged: () => {
    void loadHistory();
  },
  conversationDeleted: () => {
    showHistory.value = false;
  },
});
const title = computed(
  () =>
    conversations.value.find((item) => item.id === current.value)?.title ||
    t("assistantChat.untitled"),
);

const historyPages = computed(() =>
  Math.max(1, Math.ceil(conversations.value.length / historyPageSize.value)),
);
const historyOffset = computed(() => historyPage.value * historyPageSize.value);
const visibleHistory = computed(() =>
  conversations.value.slice(historyOffset.value, historyOffset.value + historyPageSize.value),
);
watch(historyPages, (total) => (historyPage.value = Math.min(historyPage.value, total - 1)));

async function openReading(focus = false) {
  if (props.mobile) return;
  reading.value = true;
  if (!focus) return;
  await nextTick();
  document.getElementById(readingId)?.focus({ preventScroll: true });
}

async function returnToWorkspace() {
  reading.value = false;
  await nextTick();
  readingToggle.value?.$el.focus({ preventScroll: true });
}

function handleSend(text: string) {
  if (!text.trim()) return;
  void openReading();
  void send(false, text);
}

async function runPendingLaunch(payload: AssistantDockLaunchPayload) {
  const prompt = payload.prompt?.trim();
  if (!prompt) return;
  if (busy.value || loading.value) {
    open.value = true;
    void openReading();
    toast.warning(t("assistantChat.busyCannotLaunch"));
    return;
  }
  if (payload.startNew) {
    newChat();
    showHistory.value = false;
  }
  open.value = true;
  await nextTick();
  handleSend(prompt);
}

dockLaunches.on((payload) => {
  handleDockLaunch(payload, {
    isBusy: () => busy.value || loading.value,
    isOpen: () => open.value,
    setOpen: (next) => {
      open.value = next;
    },
    openReading: () => {
      void openReading();
    },
    setPending: (next) => {
      pendingLaunch.value = next;
    },
    runLaunch: (next) => runPendingLaunch(next),
    notifyBusy: () => {
      toast.warning(t("assistantChat.busyCannotLaunch"));
    },
  });
});

/** An applied proposal can change any catalog the platform pages cache, so all of them reload. */
function refreshWorkspace() {
  workspaceChanges.emit();
  for (const queryKey of [
    workbenchKeys.all,
    datasourceKeys.all,
    ["metadata-sync-logs"],
    subjectKeys.all,
    relationColumnKeys.all,
    ontologyKeys.all,
    mcpDirectoryKeys.all,
    mcpQaLogKeys.all,
    mcpReleaseKeys.all,
    ["assistant-diff-source"],
    ["assistant-context-metric"],
  ]) {
    void queryClient.invalidateQueries({ queryKey });
  }
}

async function decideBatch(
  proposals: AssistantProposal[],
  ids: string[],
  action: "apply" | "reject",
  secrets: Record<string, string> = {},
) {
  if (batchBusy.value) return;
  batchBusy.value = true;
  let changed = false;
  try {
    const outcome = await executeProposalBatch(proposals, ids, action, (proposal, stepAction) =>
      decide(proposal, stepAction, secrets[proposal.id]),
    );
    changed = outcome.changed;
    if (outcome.skippedIds.length > 0) {
      toast.warning(
        t("assistantChat.dependentProposalsSkipped", { count: outcome.skippedIds.length }),
      );
    }
  } finally {
    if (changed) refreshWorkspace();
    batchBusy.value = false;
  }
}

async function loadHistory() {
  const request = ++historyRequest;
  historyState.value = { status: "loading" };
  try {
    const items = await listAssistantConversations("platform");
    if (request !== historyRequest) return;
    conversations.value = items;
    historyState.value = { status: "ready" };
  } catch (error) {
    if (request !== historyRequest) return;
    historyState.value = {
      status: "failed",
      message: resolveErrorMessage(normalizeError(error), t("common.loadFailed")),
    };
  }
}

function toggleHistory() {
  showHistory.value = !showHistory.value;
  if (showHistory.value) {
    reading.value = false;
    void loadHistory();
  }
}

function returnFocus(event?: Event) {
  event?.preventDefault();
  document.getElementById("assistant-dock-trigger")?.focus();
}

function closePanel() {
  open.value = false;
}

async function handleOpenChange(value: boolean) {
  if (!value) {
    historyRequest++;
    resizeDrag.value = undefined;
    if (!props.mobile && document.activeElement?.closest("#platform-assistant")) returnFocus();
    return;
  }
  void loadHistory();
  if (pendingLaunch.value) {
    const payload = pendingLaunch.value;
    pendingLaunch.value = null;
    await runPendingLaunch(payload);
    return;
  }
  if (!props.mobile) {
    await nextTick();
    document.querySelector<HTMLElement>("#platform-assistant textarea")?.focus();
  }
}
watch(open, handleOpenChange);
onMounted(() => {
  // A lazily mounted dock can render with open already true, before the open watcher runs.
  if (open.value) void handleOpenChange(true);
});

const dictDialog = ref(false);
const dictBusy = ref(false);
const dictFile = ref<File>();
const dictSubject = ref("");
const dictInstructions = ref("");
const dictItems = ref<(AssistantDraftItem & { ignored?: boolean })[]>([]);
const dictUnmatched = ref<UnmatchedDictionaryRow[]>([]);
const dictRevision = ref(0);
const dictItemsSubject = ref("");
// The dialog picks the subject of the next draft; the open draft stays bound to its own subject.
const dictDraft = useDictionaryImport(dictSubject);
const dictReview = useDictionaryImport(dictItemsSubject);
const dictProposals = computed<ReviewProposal[]>(() =>
  dictItems.value.map((item, index) => ({
    id: String(index),
    status: item.status === "already_applied" ? "APPLIED" : item.ignored ? "REJECTED" : "PENDING",
    change: {
      kind: "column",
      target_name:
        [item.target.table_name, item.target.column_name]
          .filter((name) => typeof name === "string")
          .join(".") || item.target_key,
      field: item.field,
      current_value: item.current_value,
      proposed_value: dictionaryAfter(item),
      reason: item.evidence || "",
    },
  })),
);
// An open panel can hold typed text. A running answer, a question that failed to send and
// undecided drafts outlive closing it.
useTabWork(
  () =>
    open.value ||
    busy.value ||
    Boolean(input.value.trim()) ||
    dictProposals.value.some((item) => item.status === "PENDING"),
);
const dictSubjects = ref<SubjectVO[]>([]);
const filePicker = ref<HTMLInputElement | null>(null);

function pickDictFile() {
  filePicker.value?.click();
}

async function onDictFile(event: Event) {
  const file = (event.target as HTMLInputElement).files?.[0];
  (event.target as HTMLInputElement).value = "";
  if (!file) return;
  if (!file.name.toLowerCase().endsWith(".xlsx")) {
    notifyError(new Error("xlsx"), t("assistant.invalidDictionary"));
    return;
  }
  dictFile.value = file;
  dictDialog.value = true;
  if (!dictSubjects.value.length) {
    try {
      dictSubjects.value = await allPages((page) => listSubjects(page, 100));
    } catch (error) {
      notifyError(error, t("common.loadFailed"));
    }
  }
}

async function generateDictDraft() {
  if (!dictSubject.value || dictBusy.value) return;
  dictBusy.value = true;
  try {
    const resp = await dictDraft.preview(dictFile.value, dictInstructions.value);
    dictItemsSubject.value = dictSubject.value;
    dictItems.value = resp.items.map((item) => ({ ...item }));
    dictUnmatched.value = resp.unmatched_rows;
    dictRevision.value++;
    dictDialog.value = false;
    if (resp.items.length || resp.unmatched_rows.length) void openReading();
    else notifyError(new Error("empty"), t("assistant.empty"));
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    dictBusy.value = false;
  }
}

async function decideDictionary(ids: string[], action: "apply" | "reject") {
  if (batchBusy.value) return;
  const pending = ids
    .map((id) => ({ id, item: dictItems.value[Number(id)] }))
    .filter(({ item }) => item && !item.ignored && item.status !== "already_applied");
  if (action === "reject") {
    for (const { item } of pending) item.ignored = true;
    return;
  }
  batchBusy.value = true;
  try {
    await dictReview.apply(
      pending.map(({ item }) => item),
      dictItems.value,
    );
  } finally {
    batchBusy.value = false;
  }
}

function startNewChat() {
  if (busy.value || loading.value) return;
  newChat();
  showHistory.value = false;
}

async function openConversation(id: string) {
  if (!(await resume(id))) return;
  showHistory.value = false;
  await openReading(true);
}

function openSettings() {
  open.value = false;
  void router.push("/settings/assistant");
}
</script>

<template>
  <DialogRoot :open="open" @update:open="open = $event">
    <component :is="mobile ? DialogPortal : 'div'" :class="!mobile && 'contents'">
      <Transition name="dock">
        <component
          :is="mobile ? DialogContent : 'aside'"
          v-if="open"
          id="platform-assistant"
          class="assistant-panel"
          :class="{ 'assistant-sheet': mobile }"
          :style="mobile ? undefined : { width: `${width}px`, '--dock-width': `${width}px` }"
          :aria-labelledby="mobile ? undefined : 'platform-assistant-title'"
          @close-auto-focus="returnFocus"
        >
          <div
            v-if="!mobile"
            class="dock-resize"
            role="separator"
            tabindex="0"
            aria-orientation="vertical"
            :aria-label="t('assistantChat.resizeDock')"
            :aria-valuemin="minDockWidth"
            :aria-valuemax="maxWidth"
            :aria-valuenow="width"
            @keydown="keyboardResize"
            @pointerdown="beginResize"
            @pointermove="moveResize"
            @lostpointercapture="endResize"
          />
          <div class="chat-header">
            <div class="min-w-0">
              <component
                :is="mobile ? DialogTitle : 'h2'"
                id="platform-assistant-title"
                class="font-semibold"
              >
                {{ t("assistantChat.platformTitle") }}
              </component>
              <DialogDescription v-if="mobile" class="sr-only">{{
                t("assistantChat.platformEmpty")
              }}</DialogDescription>
              <div v-if="current" class="truncate text-xs text-muted-foreground">{{ title }}</div>
            </div>
            <div class="flex items-center gap-1 shrink-0">
              <Button
                type="button"
                variant="ghost"
                size="icon-sm"
                :disabled="busy || loading"
                :aria-label="t('assistantChat.newChat')"
                @click="startNewChat"
              >
                <Plus :size="16" aria-hidden="true" />
              </Button>
              <Button
                type="button"
                variant="ghost"
                size="icon-sm"
                :aria-label="t('assistantChat.history')"
                :aria-expanded="showHistory"
                @click="toggleHistory"
              >
                <History :size="16" aria-hidden="true" />
              </Button>
              <Button
                type="button"
                variant="ghost"
                size="icon-sm"
                :aria-label="t('assistantChat.settings')"
                @click="openSettings"
              >
                <Settings :size="16" aria-hidden="true" />
              </Button>
              <Button
                type="button"
                variant="ghost"
                size="icon-sm"
                :aria-label="t('assistantChat.close')"
                @click="closePanel"
              >
                <X :size="16" aria-hidden="true" />
              </Button>
            </div>
          </div>

          <div
            v-if="showHistory"
            ref="historyPanel"
            class="history-panel"
            :aria-busy="historyState.status === 'loading'"
          >
            <div v-if="historyState.status === 'loading'" class="space-y-3 p-2" role="status">
              <span class="sr-only">{{ t("common.loading") }}</span>
              <Skeleton class="h-5 w-1/2" />
              <Skeleton class="h-5 w-5/6" />
              <Skeleton class="h-5 w-4/6" />
            </div>
            <div v-else-if="historyState.status === 'failed'" class="p-2 text-body" role="status">
              <p class="break-words">{{ historyState.message }}</p>
              <Button type="button" variant="link" @click="loadHistory">
                {{ t("common.refresh") }}
              </Button>
            </div>
            <p v-else-if="!conversations.length" class="surface-empty" role="status">
              {{ t("assistantChat.noSessions") }}
            </p>
            <template v-else>
              <div v-if="historyPages > 1" class="history-pagination">
                <Button
                  type="button"
                  size="icon-sm"
                  variant="outline"
                  :disabled="historyPage === 0"
                  :aria-label="t('assistantChat.previousHistoryPage')"
                  @click="historyPage--"
                >
                  <ChevronLeft :size="16" aria-hidden="true" />
                </Button>
                <span aria-live="polite">
                  {{
                    t("common.tableRange", {
                      first: historyOffset + 1,
                      last: historyOffset + visibleHistory.length,
                      total: conversations.length,
                    })
                  }}
                </span>
                <Button
                  type="button"
                  size="icon-sm"
                  variant="outline"
                  :disabled="historyPage + 1 >= historyPages"
                  :aria-label="t('assistantChat.nextHistoryPage')"
                  @click="historyPage++"
                >
                  <ChevronRight :size="16" aria-hidden="true" />
                </Button>
              </div>
              <div v-for="item in visibleHistory" :key="item.id" class="history-row">
                <button
                  type="button"
                  :disabled="busy || loading"
                  class="cursor-pointer flex-1 truncate text-left text-body"
                  :aria-current="current === item.id ? 'true' : undefined"
                  @click="openConversation(item.id)"
                >
                  {{ item.title || t("assistantChat.untitled") }}
                </button>
                <Button
                  type="button"
                  variant="ghost"
                  size="icon-sm"
                  :disabled="busy || loading"
                  :aria-label="t('assistantChat.rename')"
                  @click="editConversation(item, false)"
                >
                  <Pencil :size="14" aria-hidden="true" />
                </Button>
                <Button
                  type="button"
                  variant="link-destructive"
                  size="icon-sm"
                  :disabled="busy || loading"
                  :aria-label="t('assistantChat.delete')"
                  @click="editConversation(item, true)"
                >
                  <Trash2 :size="14" aria-hidden="true" />
                </Button>
              </div>
            </template>
          </div>

          <template v-else>
            <ul
              v-if="chips.some(([, label]) => label)"
              class="context-chips"
              :aria-label="t('assistantChat.pageContext')"
            >
              <template v-for="[key, label] in chips" :key="key">
                <li v-if="key && label" :title="label">
                  <strong>{{ t(key) }}:</strong> {{ label }}
                </li>
              </template>
            </ul>
            <div v-if="!props.mobile && reading" class="reading-mode">
              <span>{{ t("assistantChat.readingMode") }}</span>
              <Button type="button" size="sm" variant="ghost" @click="returnToWorkspace">
                {{ t("assistantChat.returnToWorkspace") }}
              </Button>
            </div>
            <ChatTranscript
              v-if="conversationActive"
              :scroll-id="readingId"
              :turns="turns"
              :busy="busy"
              :loading="loading"
              :active-tool="activeTool"
              :draft="draft"
              :in-flight="inFlight"
              :notice="notice"
              :rerunning="rerunning"
              :rerun-results="rerunResults"
              :queries-disabled="capabilities?.mcp_enabled !== true"
              @rerun="rerun"
            >
              <template #proposals="{ proposals }">
                <AssistantProposalReview
                  :proposals="proposals"
                  :busy="proposalBusy"
                  :conflicts="conflicts"
                  :batch-busy="batchBusy"
                  @decide="(ids, action, secrets) => decideBatch(proposals, ids, action, secrets)"
                />
              </template>
              <template #empty>
                <div class="flex flex-col items-center gap-2 px-6 py-10 text-center">
                  <div class="assistant-idle-icon">
                    <Sparkles :size="20" aria-hidden="true" />
                  </div>
                  <p class="text-sm font-semibold">{{ t("assistantChat.platformEmptyTitle") }}</p>
                  <p class="text-body text-muted-foreground leading-relaxed max-w-[300px]">
                    {{ t("assistantChat.platformEmpty") }}
                  </p>
                </div>
              </template>
              <AssistantProposalReview
                :key="dictRevision"
                :proposals="dictProposals"
                :busy="proposalBusy"
                :batch-busy="batchBusy"
                @decide="decideDictionary"
              />
              <!-- The transcript opens scrolled to its end, so the notice follows the draft. -->
              <DictionaryUnmatchedRows :rows="dictUnmatched" />
              <template #after>
                <Button
                  v-if="turns.length && !busy"
                  type="button"
                  variant="link"
                  class="self-start"
                  :disabled="loading || turns[turns.length - 1]?.status === 'RUNNING'"
                  @click="send(true)"
                >
                  <RotateCcw :size="14" class="mr-1" aria-hidden="true" />{{
                    t("assistantChat.retry")
                  }}
                </Button>
              </template>
            </ChatTranscript>
            <div v-else class="assistant-idle">
              <div class="assistant-idle-body">
                <div class="assistant-idle-icon">
                  <Sparkles :size="20" aria-hidden="true" />
                </div>
                <p class="font-semibold">
                  {{ t("assistantChat.platformEmptyTitle") }}
                </p>
                <p v-if="!turns.length" class="assistant-idle-help">
                  {{ t("assistantChat.platformEmpty") }}
                </p>
                <Button
                  ref="readingToggle"
                  type="button"
                  variant="outline"
                  @click="openReading(true)"
                >
                  <BookOpen :size="16" aria-hidden="true" />
                  {{ t("assistantChat.readConversation") }}
                </Button>
              </div>
            </div>

            <div v-if="!busy && !loading" class="dock-suggestions flex flex-wrap gap-2 px-3 py-1">
              <Suggestion
                v-for="prompt in prompts"
                :key="prompt"
                class="h-auto whitespace-normal text-left"
                :suggestion="t(`assistantChat.${prompt}`)"
                @click="handleSend(t(`assistantChat.${prompt}`))"
              />
            </div>

            <ChatComposer
              :key="composerRevision"
              :busy="busy"
              :loading="loading"
              :input="input"
              form-class="chat-input"
              @send="handleSend"
              @stop="stop"
            >
              <template #tools>
                <Button
                  type="button"
                  variant="ghost"
                  size="icon-sm"
                  :disabled="busy || loading"
                  :aria-label="t('assistant.uploadDict')"
                  @click="pickDictFile"
                >
                  <Paperclip :size="15" aria-hidden="true" />
                </Button>
                <input
                  ref="filePicker"
                  type="file"
                  accept=".xlsx"
                  class="hidden"
                  @change="onDictFile"
                />
              </template>
            </ChatComposer>

            <Dialog :open="dictDialog" @update:open="!dictBusy && (dictDialog = $event)">
              <ModalContent class="max-w-sm">
                <DialogHeader
                  ><ModalTitle>{{ t("assistant.dictionary") }}</ModalTitle>
                  <ModalDescription class="break-all">{{
                    dictFile?.name
                  }}</ModalDescription></DialogHeader
                >
                <Select v-model="dictSubject" :disabled="dictBusy">
                  <SelectTrigger class="w-full" :aria-label="t('assistant.subjectSelect')"
                    ><SelectValue :placeholder="t('assistant.subjectSelect')"
                  /></SelectTrigger>
                  <SelectContent>
                    <SelectItem
                      v-for="subject in dictSubjects"
                      :key="subject.id"
                      :value="subject.id"
                      >{{ subject.name }}</SelectItem
                    >
                  </SelectContent>
                </Select>
                <Textarea
                  v-model="dictInstructions"
                  :rows="3"
                  :disabled="dictBusy"
                  :aria-label="t('assistant.instructions')"
                />
                <DialogFooter>
                  <Button
                    type="button"
                    variant="outline"
                    :disabled="dictBusy"
                    @click="dictDialog = false"
                    >{{ t("common.cancel") }}</Button
                  >
                  <Button
                    type="button"
                    :disabled="!dictSubject || batchBusy || dictBusy"
                    @click="generateDictDraft"
                    ><LoaderCircle v-if="dictBusy" class="animate-spin" aria-hidden="true" />{{
                      t("assistant.generate")
                    }}</Button
                  >
                </DialogFooter>
              </ModalContent>
            </Dialog>
          </template>
        </component>
      </Transition>
    </component>
  </DialogRoot>
</template>

<style scoped>
.assistant-panel {
  position: relative;
  display: flex;
  flex: 0 0 auto;
  min-height: 0;
  flex-direction: column;
  overflow: clip;
  background: var(--surface-default);
  border-inline-start: 1px solid var(--stroke-default);
  box-shadow: var(--shadow-card);
}

.assistant-sheet {
  position: fixed;
  inset: 0;
  z-index: 60;
  width: 100%;
  height: 100dvh;
  border: 0;
  box-shadow: none;
  padding-bottom: env(safe-area-inset-bottom);
}

.dock-resize {
  position: absolute;
  inset-block: 0;
  inset-inline-start: 0;
  width: 6px;
  z-index: 2;
  cursor: col-resize;
  touch-action: none;
}

.dock-resize:hover,
.dock-resize:focus-visible {
  border-inline-start: 2px solid var(--brand-primary);
}

.context-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  padding: 8px 14px;
  background: var(--surface-subtle);
  border-block-end: 1px solid var(--stroke-default);
}

.context-chips li {
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  padding: 2px 9px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-pill);
  background: var(--surface-default);
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}

.chat-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 12px 16px;
  background: var(--surface-default);
  border-bottom: 1px solid var(--stroke-default);
}

.history-panel {
  flex: 1;
  min-block-size: 0;
  overflow: clip;
  padding: 8px;
}

.history-pagination,
.reading-mode {
  display: flex;
  flex: none;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  padding: 4px 8px;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}

.reading-mode {
  border-block-end: 1px solid var(--stroke-default);
}

.history-row {
  display: flex;
  align-items: center;
  gap: 6px;
  min-block-size: 40px;
  padding: 4px 10px;
  border-radius: var(--radius-control);
  cursor: pointer;
  transition: background-color var(--xiaoai-motion);
}

.history-row:hover {
  background: var(--surface-subtle);
}

.history-row:focus-visible,
.history-row:has(:focus-visible) {
  outline: 2px solid var(--focus-ring);
  outline-offset: -2px;
}

.history-row > button:focus-visible {
  outline: none;
}

.assistant-idle {
  display: grid;
  min-block-size: 0;
  flex: 1;
  place-items: center;
}

.assistant-idle-body {
  display: grid;
  max-inline-size: 21rem;
  justify-items: center;
  gap: 10px;
  padding: 8px 16px;
  text-align: center;
  font-size: var(--font-size-body);
}

.assistant-idle-icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 44px;
  height: 44px;
  border-radius: var(--radius-pill);
  background: var(--brand-soft);
  color: var(--brand-link);
}

.assistant-idle-help {
  color: var(--ink-secondary);
}

@media (height < 33rem) {
  .assistant-idle-help {
    display: none;
  }
}

.context-chips,
.chat-header,
:deep(.chat-input) {
  flex-shrink: 0;
}

:deep(.chat-input) {
  border: none;
  border-top: 1px solid var(--stroke-default);
  box-shadow: none;
}

@media (prefers-reduced-motion: no-preference) {
  .dock-enter-active,
  .dock-leave-active {
    transition: max-width 160ms ease;
    max-width: var(--dock-width);
  }

  .dock-enter-from,
  .dock-leave-to {
    max-width: 0;
  }

  .assistant-sheet.dock-enter-active,
  .assistant-sheet.dock-leave-active {
    max-width: none;
    transition: opacity 160ms ease;
  }

  .assistant-sheet.dock-enter-from,
  .assistant-sheet.dock-leave-to {
    opacity: 0;
  }
}
</style>
