<script setup lang="ts">
import ConversationPane from "~/components/layouts/ConversationPane.vue";
import { computed, defineAsyncComponent, nextTick, ref, shallowRef, watch } from "vue";
import { useQuery, useQueryClient } from "@tanstack/vue-query";
import { refDebounced, until, useLocalStorage, useMediaQuery } from "@vueuse/core";
import { BookOpen, PanelLeftClose, PanelLeftOpen, Plus } from "@lucide/vue";
import { toast } from "vue-sonner";
import { confirm } from "~/composables/confirm";
import { useI18n } from "vue-i18n";
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute, useRouter } from "vue-router";
import {
  canReportFailureGap,
  listAssistantCapabilities,
  listAssistantConversations,
  reportAssistantGap,
  resolveFeedbackAction,
  setAssistantFeedback,
  type AssistantConversation,
  type AssistantFeedback,
  type AssistantGapReport,
  type AssistantReasoningEffort,
  type AssistantTurn,
} from "~/api/assistantChat";
import { allPages, notifyError } from "~/api/http";
import { listMcpServices } from "~/api/mcp-service";
import { getSubject } from "~/api/subject";
import { loadQuestionItem, readSubjectEntry } from "~/components/subject/subjectQuestion";
import { assistantChatKeys, subjectKeys } from "~/api/query-keys";
import { Button } from "~/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "~/components/ui/dialog";
import { Textarea } from "~/components/ui/textarea";
import { Empty, EmptyContent, EmptyTitle } from "~/components/ui/empty";
import ChatRequestOptions from "~/components/chat/ChatRequestOptions.vue";
import ChatCommandTextarea from "~/components/chat/ChatCommandTextarea.vue";
import ChatComposer from "~/components/chat/ChatComposer.vue";
import ChatWelcome from "~/components/chat/ChatWelcome.vue";
import ChatHistory from "~/components/chat/ChatHistory.vue";
import ChatTranscript from "~/components/chat/ChatTranscript.vue";
import ChatFeedbackDialog, {
  type ChatFeedbackMode,
  type ChatFeedbackSubmission,
} from "~/components/chat/ChatFeedbackDialog.vue";
import ConversationWorkspaceShell from "~/components/layouts/ConversationWorkspaceShell.vue";
import type { ChatArtifact } from "~/components/chat/rich/chatArtifact";
import { useRunningConversation } from "~/composables/useRunningConversation";
import { useAssistantChat } from "~/composables/useAssistantChat";
import { useTabWork } from "~/plugins/lazy-load";
import { useAuthStore } from "~/stores/auth";
import { useChatDrafts } from "~/stores/chatDrafts";
import { assistantReportPlainText } from "~/components/assistant/assistantReport";
import { copyToClipboard } from "~/utils/clipboard";

const ChatArtifactPanel = defineAsyncComponent(
  () => import("~/components/chat/rich/ChatArtifactPanel.vue"),
);
const { t } = useI18n();
const route = useRoute();
const router = useRouter();
const queryClient = useQueryClient();
const auth = useAuthStore();
const { drafts } = useChatDrafts();
const requestedId = computed(() => (typeof route.query.c === "string" ? route.query.c : undefined));
const search = ref("");
const keyword = refDebounced(
  computed(() => search.value.trim()),
  250,
);
const pendingSearch = computed(() => search.value.trim() !== keyword.value);
const selectedQuestion = shallowRef<{ sessionId: string; turnId: string; keyword: string }>();
watch(search, () => (selectedQuestion.value = undefined));
watch(requestedId, (id) => {
  if (id !== selectedQuestion.value?.sessionId) selectedQuestion.value = undefined;
});
const historyOpen = ref(false);
const compactHistory = useMediaQuery("(max-width: 960px)");
const historyCollapsed = useLocalStorage("xiaoai.chat.history-collapsed", false);
const historyRetry = shallowRef<{ term: string }>();
const historyRetrying = computed(() => historyRetry.value?.term === keyword.value);
const historyVisible = computed(() =>
  compactHistory.value ? historyOpen.value : !historyCollapsed.value,
);
const historyPanel = ref<InstanceType<typeof ChatHistory>>();
const commandInput = ref<InstanceType<typeof ChatCommandTextarea>>();
const unavailable = ref(false);
const loadAttempt = ref(0);
const serviceId = ref<string>();
const entry = computed(() => (requestedId.value ? undefined : readSubjectEntry(route.query)));
const requestedSubject = computed(() => entry.value?.subject);
const subjectId = ref(requestedSubject.value);
const requestedItem = computed(() => entry.value?.item);
const itemState = ref<"loading" | "failed">();
const initialQuestion = ref("");
const resolvingSession = ref(!!requestedId.value);
const selectOnlyService = ref(false);
const requestedService = computed(() =>
  !requestedId.value && !entry.value && typeof route.query.service === "string"
    ? route.query.service
    : undefined,
);
const draftKey = computed(() => {
  if (requestedId.value) return requestedId.value;
  if (entry.value?.invalid) return `invalid:${route.fullPath}`;
  if (requestedItem.value)
    return JSON.stringify([
      requestedSubject.value,
      requestedItem.value.kind,
      requestedItem.value.id,
    ]);
  if (requestedSubject.value) return `subject:${requestedSubject.value}`;
  return requestedService.value ? `service:${requestedService.value}` : "";
});
let editingKey: string | undefined;
const restoredService = ref<string>();
const serviceToVerify = computed(() => requestedService.value || restoredService.value);
const activeServiceId = computed({
  get: () => serviceToVerify.value || serviceId.value,
  set: (id: string | undefined) => {
    selectOnlyService.value = false;
    restoredService.value = undefined;
    serviceId.value = id;
    if (requestedService.value && requestedService.value !== id) {
      // Keep typed text. An empty linked composer can resume the target service's draft.
      if (input.value.trim() || drafts.get("")?.serviceId !== id) editingKey = "";
      void navigate(undefined, true);
    }
  },
});
const modelId = ref<string>();
const reasoningEffort = ref<AssistantReasoningEffort>();
const editTarget = ref<AssistantTurn>();
const editedText = ref("");
const editorOpen = ref(false);
const feedbackPending = ref(new Set<string>());
const gapReportPending = ref(new Set<string>());
const gapReported = ref(new Set<string>());
type FeedbackDialogTarget =
  | {
      mode: "feedback";
      conversationId: string;
      turnId: string;
      replyId: string;
      turn: AssistantTurn;
    }
  | {
      mode: "gap";
      conversationId: string;
      turnId: string;
      turn: AssistantTurn;
    };
const feedbackDialog = ref<FeedbackDialogTarget>();
const feedbackDialogPending = computed(() => {
  const target = feedbackDialog.value;
  if (!target) return false;
  return target.mode === "feedback"
    ? feedbackPending.value.has(target.replyId)
    : gapReportPending.value.has(target.turnId);
});
const feedbackDialogOpen = computed({
  get: () => !!feedbackDialog.value,
  set: (value: boolean) => {
    if (!value) {
      if (feedbackDialogPending.value) return;
      feedbackDialog.value = undefined;
    }
  },
});
const feedbackDialogMode = computed<ChatFeedbackMode>(
  () => feedbackDialog.value?.mode ?? "feedback",
);
const historyControl = ref<{ $el: HTMLElement }>();
const artifact = shallowRef<ChatArtifact>();
const artifactRegion = ref<HTMLElement>();
const replacesMain = useMediaQuery("(max-width: 1279px)");
const previewOnly = computed(() => !!artifact.value && replacesMain.value);
let previewOpener: HTMLElement | undefined;
const history = useQuery({
  queryKey: computed(() => assistantChatKeys.history(auth.user?.id, keyword.value)),
  queryFn: ({ signal }) => listAssistantConversations("chat", keyword.value || undefined, signal),
  enabled: computed(() => !!auth.user),
  meta: { inlineError: true },
});
const capabilities = useQuery({
  queryKey: computed(() => assistantChatKeys.capabilities(auth.user?.id)),
  queryFn: ({ signal }) => listAssistantCapabilities(signal),
  enabled: computed(() => !!auth.user),
});
const commandsEnabled = computed(() => capabilities.data.value?.commands_enabled === true);
const mcpEnabled = computed(() => capabilities.data.value?.mcp_enabled === true);
const models = computed(() => capabilities.data.value?.models ?? []);
const effectiveModel = computed(() =>
  modelId.value
    ? models.value.find(({ id }) => id === modelId.value)
    : models.value.find(({ is_default }) => is_default),
);
const efforts = computed(() => effectiveModel.value?.reasoning_efforts ?? []);
const subject = useQuery({
  queryKey: computed(() => subjectKeys.detail(subjectId.value ?? "")),
  queryFn: ({ signal }) => getSubject(subjectId.value!, signal),
  enabled: computed(() => !!auth.user && !!subjectId.value && !resolvingSession.value),
  staleTime: 0,
  meta: { inlineError: true },
});
const subjectBlocked = computed(
  () => !!subjectId.value && (subject.isFetching.value || !subject.isSuccess.value),
);
const services = useQuery({
  queryKey: computed(() => assistantChatKeys.services(auth.user?.id, subjectId.value)),
  queryFn: ({ signal }) => {
    const id = subjectId.value;
    return allPages((page) => listMcpServices(page, 100, undefined, "PUBLISHED", signal, id));
  },
  enabled: computed(
    () =>
      !!auth.user &&
      mcpEnabled.value &&
      !resolvingSession.value &&
      !subjectBlocked.value &&
      !entry.value?.invalid,
  ),
  staleTime: 0,
  meta: { inlineError: true },
});
const subjectOptionsPending = computed(
  () =>
    !!subjectId.value &&
    (!capabilities.isSuccess.value ||
      (mcpEnabled.value && (!services.isSuccess.value || services.isFetching.value))),
);
const retryingOptions = ref<"capabilities" | "services">();
async function reloadOptions() {
  if (retryingOptions.value) return;
  retryingOptions.value = capabilities.isError.value ? "capabilities" : "services";
  await (retryingOptions.value === "capabilities" ? capabilities : services).refetch();
  retryingOptions.value = undefined;
}

const {
  busy,
  loading,
  current,
  currentTitle,
  turns,
  visibleTurns,
  transcriptRevision,
  trace,
  draft,
  failures,
  inFlight,
  input,
  notice,
  composerRevision,
  rerunResults,
  rerunning,
  editConversation,
  newChat,
  resume,
  rerun,
  send,
  stop,
} = useAssistantChat({
  traceEnabled: true,
  mode: "chat",
  accessChanged: () => {
    if (subjectId.value) void subject.refetch();
    else if (mcpEnabled.value) void services.refetch();
  },
  context: () => {
    const service = mcpEnabled.value && activeServiceId.value;
    if (!subjectId.value && !service) return;
    return {
      ...(subjectId.value && { subject_id: subjectId.value }),
      ...(service && { mcp_service_id: service }),
    };
  },
  modelOptions: () => ({ model_id: modelId.value, reasoning_effort: reasoningEffort.value }),
  historyChanged: () => {
    void queryClient.invalidateQueries({ queryKey: assistantChatKeys.histories(auth.user?.id) });
  },
  conversationCreated: (id) => {
    if (router.currentRoute.value.path === "/chat" && !requestedId.value) {
      drafts.delete(draftKey.value);
      editingKey = id;
      initialQuestion.value = "";
      serviceId.value = activeServiceId.value;
      restoredService.value = undefined;
      void navigate(id, true);
    }
  },
  conversationDeleted: () => {
    subjectId.value = undefined;
    serviceId.value = undefined;
    restoredService.value = undefined;
    clearPreview();
    void navigate(undefined, true);
  },
  discardDraft: (id) => drafts.delete(id),
});
const editedDraft = computed(
  () => !!input.value.trim() && (input.value !== initialQuestion.value || !!activeServiceId.value),
);
useTabWork(() => editedDraft.value);
const switching = computed(() => requestedId.value !== current.value && !busy.value);
const runningConversation = computed(() =>
  !busy.value && !loading.value && !switching.value && turns.value.at(-1)?.status === "RUNNING"
    ? current.value
    : undefined,
);
const { failed: followFailed, retry: retryFollow } = useRunningConversation(
  runningConversation,
  (detail) => {
    turns.value = detail.turns;
    rerunResults.value = {};
    currentTitle.value = detail.conversation.title;
    if (notice.value === "busyElsewhere") notice.value = "";
    void queryClient.invalidateQueries({ queryKey: assistantChatKeys.histories(auth.user?.id) });
  },
);
watch([requestedId, current], () => {
  feedbackDialog.value = undefined;
});
const welcome = computed(
  () =>
    !loading.value &&
    !switching.value &&
    !visibleTurns.value.length &&
    !busy.value &&
    !notice.value,
);
const title = computed(
  () =>
    history.data.value?.find(({ id }) => id === current.value)?.title ??
    currentTitle.value ??
    (current.value ? t("assistantChat.untitled") : t("assistantChat.title")),
);
const replacedCount = computed(() => (editTarget.value ? laterTurns(editTarget.value) : 0));

function saveDraft() {
  const key = draftKey.value;
  if (!auth.user || editingKey !== key || current.value !== requestedId.value) return;
  if (editedDraft.value)
    drafts.set(key, {
      text: input.value,
      subjectId: subjectId.value,
      awaitingService: selectOnlyService.value,
      serviceId: activeServiceId.value,
    });
  else drafts.delete(key);
}

function restoreDraft(key: string) {
  editingKey = key;
  const saved = drafts.get(key);
  if (!saved) return;
  drafts.delete(key);
  input.value = saved.text;
  subjectId.value = saved.subjectId;
  selectOnlyService.value = saved.awaitingService === true;
  restoredService.value = requestedService.value ? undefined : saved.serviceId;
  composerRevision.value++;
}

onBeforeRouteLeave(saveDraft);
// A linked service belongs to the departing URL, even if the next conversation fails to load.
onBeforeRouteUpdate(saveDraft);

watch(
  [draftKey, loadAttempt],
  async ([key, attempt], [, previousAttempt], onCleanup) => {
    const id = requestedId.value;
    const sameConversation = id === current.value && key === editingKey;
    unavailable.value = false;
    itemState.value = undefined;
    if (sameConversation && attempt === previousAttempt && !requestedItem.value) {
      resolvingSession.value = false;
      drafts.delete(key);
      return;
    }
    if (sameConversation) saveDraft();
    const controller = new AbortController();
    onCleanup(() => controller.abort());
    historyOpen.value = false;
    editorOpen.value = false;
    clearPreview();
    if (busy.value) {
      stop();
      await until(busy).toBe(false);
      if (controller.signal.aborted) return;
    }
    resolvingSession.value = !!id;
    // Keep the current draft's scope until a different conversation has loaded.
    if (id) {
      const detail = await resume(id, controller.signal);
      if (controller.signal.aborted) return;
      unavailable.value = !detail;
      if (!detail) return;
      if (!sameConversation) {
        selectOnlyService.value = false;
        initialQuestion.value = "";
        subjectId.value = detail.scope?.subject_id;
        serviceId.value = undefined;
        restoredService.value = detail.scope?.mcp_service_id ?? undefined;
      }
      resolvingSession.value = false;
    } else {
      newChat(true);
      editingKey = undefined;
      initialQuestion.value = "";
      subjectId.value = requestedSubject.value;
      serviceId.value = undefined;
      restoredService.value = undefined;
      const target = requestedItem.value;
      // A definition question starts with the subject's current catalog. The user may choose a published service.
      selectOnlyService.value =
        !!subjectId.value && !entry.value?.invalid && !target && !drafts.has(key);
      if (entry.value?.invalid) {
        itemState.value = "failed";
        return;
      }
      if (subjectId.value && target) {
        itemState.value = "loading";
        try {
          const item = await loadQuestionItem(subjectId.value, target, controller.signal);
          if (controller.signal.aborted) return;
          if (!item) {
            itemState.value = "failed";
            return;
          }
          initialQuestion.value =
            item.kind === "metric"
              ? t("assistantChat.metricQuestion", { name: item.name, code: item.code })
              : t("assistantChat.termQuestion", { name: item.name });
          input.value = initialQuestion.value;
          itemState.value = undefined;
        } catch {
          if (!controller.signal.aborted) itemState.value = "failed";
          return;
        }
      }
    }
    restoreDraft(key);
  },
  { immediate: true },
);

watch(models, (items) => {
  if (modelId.value && !items.some(({ id }) => id === modelId.value)) modelId.value = undefined;
});

watch(
  () => effectiveModel.value?.id,
  () => {
    reasoningEffort.value = undefined;
  },
);

watch(efforts, () => {
  if (reasoningEffort.value && !efforts.value.includes(reasoningEffort.value))
    reasoningEffort.value = undefined;
});

watch(
  [mcpEnabled, services.data, services.isFetching, selectOnlyService, subjectBlocked],
  ([enabled, items, fetching, select, blocked]) => {
    if (select && enabled && !blocked && !fetching && services.isSuccess.value && items) {
      selectOnlyService.value = false;
      if (items.length === 1) serviceId.value = items[0]!.id;
    }
    if (
      serviceId.value &&
      (!enabled || (items && !items.some(({ id }) => id === serviceId.value)))
    ) {
      restoredService.value = serviceId.value;
      serviceId.value = undefined;
    }
  },
);

const linkAttempt = ref(0);
const checkingService = ref(false);
const verifiedService = ref<string>();
watch(
  [serviceToVerify, linkAttempt, () => auth.user?.id, subjectBlocked, subjectId],
  async ([id, , user, blocked], _, onCleanup) => {
    verifiedService.value = undefined;
    checkingService.value = !!id;
    if (!id || !user || blocked) return;
    let active = true;
    onCleanup(() => {
      active = false;
    });
    const capability = await capabilities.refetch({ cancelRefetch: false });
    if (!active) return;
    if (capability.isSuccess && capability.data.mcp_enabled) {
      const catalog = await services.refetch({ cancelRefetch: false });
      if (!active) return;
      if (catalog.isSuccess && catalog.data.some((item) => item.id === id))
        verifiedService.value = id;
    }
    checkingService.value = false;
  },
  { immediate: true },
);
const serviceBlocked = computed(
  () =>
    !!serviceToVerify.value &&
    (verifiedService.value !== serviceToVerify.value ||
      !mcpEnabled.value ||
      !services.data.value?.some((item) => item.id === serviceToVerify.value)),
);

function continueWithoutService() {
  activeServiceId.value = undefined;
}

function navigate(id?: string, replace = false) {
  const destination = { path: "/chat", query: id ? { c: id } : {} };
  return replace ? router.replace(destination) : router.push(destination);
}

function startNew() {
  clearPreview();
  if (compactHistory.value && historyOpen.value) void closeHistory();
  if (requestedId.value || requestedService.value || entry.value) void navigate();
  else {
    newChat(true);
    restoredService.value = undefined;
    serviceId.value = undefined;
  }
}

function selectConversation(item: AssistantConversation) {
  if (pendingSearch.value) return;
  if (compactHistory.value && historyOpen.value) void closeHistory();
  selectedQuestion.value = item.match
    ? { sessionId: item.id, turnId: item.match.turn_id, keyword: keyword.value }
    : undefined;
  if (item.id !== requestedId.value) {
    void navigate(item.id);
    return;
  }
  const match = item.match;
  if (
    unavailable.value ||
    (match &&
      !turns.value.some(
        (turn) => turn.id === match.turn_id && turn.message.includes(match.excerpt),
      ))
  )
    loadAttempt.value++;
}

async function toggleHistory() {
  if (historyVisible.value) {
    await closeHistory();
    return;
  }
  if (compactHistory.value) historyOpen.value = true;
  else historyCollapsed.value = false;
  await nextTick();
  historyPanel.value?.focusSearch();
}

async function closeHistory() {
  if (compactHistory.value) historyOpen.value = false;
  else historyCollapsed.value = true;
  await nextTick();
  historyControl.value?.$el.focus();
}

async function reloadHistory(event: MouseEvent) {
  const button = event.currentTarget;
  const keyboard = event.detail === 0;
  const term = search.value.trim();
  const path = route.fullPath;
  if (historyRetrying.value || term !== keyword.value) return;
  const request = { term };
  historyRetry.value = request;

  const { isSuccess } = await history.refetch();
  if (historyRetry.value !== request) return;
  const sameView = () =>
    historyVisible.value && route.fullPath === path && search.value.trim() === term;
  const restoreFocus = isSuccess && keyboard && sameView() && document.activeElement === button;
  historyRetry.value = undefined;
  if (!restoreFocus) return;
  await nextTick();
  if (sameView() && document.activeElement === document.body) historyPanel.value?.focusSearch();
}

function laterTurns(turn: AssistantTurn) {
  const index = turns.value.findIndex(({ id }) => id === turn.id);
  return index < 0 ? 0 : turns.value.length - index - 1;
}

async function retry(turn: AssistantTurn) {
  const id = current.value;
  const count = laterTurns(turn);
  if (count) {
    if (
      !(await confirm({
        title: t("assistantChat.replaceTitle"),
        description: t("assistantChat.replaceWarning", { count }),
        confirmText: t("assistantChat.replaceConfirm"),
        cancelText: t("common.cancel"),
        tone: "danger",
      }))
    )
      return;
  }
  if (current.value === id && !runningConversation.value) {
    clearPreview();
    resetGapReport(turn);
    await send(true, turn.message, turn.id);
  }
}

function openEditor(turn: AssistantTurn) {
  editTarget.value = turn;
  editedText.value = turn.message;
  editorOpen.value = true;
}

function resend() {
  if (!editTarget.value || runningConversation.value) return;
  editorOpen.value = false;
  clearPreview();
  resetGapReport(editTarget.value);
  void send(false, editedText.value, editTarget.value.id);
}

function resetGapReport(turn: AssistantTurn) {
  const index = turns.value.findIndex(({ id }) => id === turn.id);
  const affected = index < 0 ? [turn] : turns.value.slice(index);
  for (const item of affected) gapReported.value.delete(item.id);
  feedbackDialog.value = undefined;
}

async function openPreview(item: ChatArtifact) {
  const focused = document.activeElement;
  if (focused instanceof HTMLElement && !artifactRegion.value?.contains(focused)) {
    previewOpener = focused;
  }
  artifact.value = item;
  await nextTick();
  artifactRegion.value?.focus();
}

watch(turns, (items) => {
  const preview = artifact.value;
  if (preview && !items.some((item) => item.reply?.includes(preview.code))) clearPreview();
});

function clearPreview() {
  artifact.value = undefined;
  previewOpener = undefined;
}

async function closePreview() {
  const opener = previewOpener;
  clearPreview();
  await nextTick();
  opener?.focus();
}

async function copyReply(turn: AssistantTurn) {
  if (turn.reply && (await copyToClipboard(assistantReportPlainText(turn.reply)))) {
    toast.success(t("assistantChat.copiedReply"));
  } else toast.error(t("assistantChat.copyFailed"));
}

async function feedback(turn: AssistantTurn, rating: NonNullable<AssistantFeedback>) {
  const id = turn.reply_id;
  if (!id || feedbackPending.value.has(id)) return;
  const next = turn.feedback === rating ? null : rating;
  if (resolveFeedbackAction(turn, rating) === "report-gap") {
    const conversationId = current.value;
    if (!conversationId || busy.value) return;
    feedbackDialog.value = {
      mode: "feedback",
      conversationId,
      turnId: turn.id,
      replyId: id,
      turn,
    };
    return;
  }
  feedbackPending.value.add(id);
  try {
    await setAssistantFeedback(id, next);
    turn.feedback = next;
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    feedbackPending.value.delete(id);
  }
}

function openGapReport(turn: AssistantTurn) {
  const conversationId = current.value;
  if (!conversationId || busy.value || !canReportFailureGap(turn)) return;
  if (gapReportPending.value.has(turn.id) || gapReported.value.has(turn.id)) return;
  feedbackDialog.value = {
    mode: "gap",
    conversationId,
    turnId: turn.id,
    turn,
  };
}

async function submitFeedbackDialog(submission: ChatFeedbackSubmission) {
  const target = feedbackDialog.value;
  if (!target) return;
  if (target.mode === "feedback") {
    if (feedbackPending.value.has(target.replyId)) return;
    const report: AssistantGapReport | undefined =
      submission.reportGap && submission.category
        ? { category: submission.category, description: submission.description }
        : undefined;
    feedbackPending.value.add(target.replyId);
    try {
      await setAssistantFeedback(target.replyId, "DOWN", undefined, report);
      if (current.value === target.conversationId) {
        const liveTurn = turns.value.find((item) => item.reply_id === target.replyId);
        if (liveTurn) liveTurn.feedback = "DOWN";
      }
      if (report) toast.success(t("chatFeedback.reportSuccess"));
      if (feedbackDialog.value === target) feedbackDialog.value = undefined;
    } catch (error) {
      notifyError(error, t("common.operationFailed"));
    } finally {
      feedbackPending.value.delete(target.replyId);
    }
    return;
  }
  if (gapReportPending.value.has(target.turnId) || gapReported.value.has(target.turnId)) return;
  if (!submission.category) return;
  gapReportPending.value.add(target.turnId);
  try {
    await reportAssistantGap(target.turnId, {
      category: submission.category,
      description: submission.description,
    });
    gapReported.value.add(target.turnId);
    toast.success(t("chatFeedback.gapReportSuccess"));
    if (feedbackDialog.value === target) feedbackDialog.value = undefined;
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    gapReportPending.value.delete(target.turnId);
  }
}
</script>

<template>
  <ConversationWorkspaceShell :history-open="historyVisible" :preview-open="!!artifact">
    <template #history>
      <ChatHistory
        v-show="historyVisible"
        ref="historyPanel"
        v-model="search"
        class="chat-history"
        :class="{ 'is-open': historyOpen }"
        :inert="previewOnly"
        :items="history.data.value ?? []"
        :active-id="unavailable ? undefined : requestedId"
        :busy="busy || loading"
        :loading="pendingSearch || history.isPending.value"
        :failed="!pendingSearch && history.isError.value"
        :retrying="!pendingSearch && historyRetrying"
        @create="startNew"
        @select="selectConversation"
        @manage="editConversation"
        @reload="reloadHistory"
        @close="closeHistory"
        @keydown.esc.stop="closeHistory"
      />
    </template>
    <ConversationPane
      class="chat-main"
      :dock-toolbar="!compactHistory && !previewOnly"
      :class="{ 'history-open': historyOpen }"
      :inert="previewOnly"
      aria-labelledby="chat-title"
    >
      <template #toolbar>
        <Button
          ref="historyControl"
          type="button"
          variant="ghost"
          size="icon"
          class="shrink-0"
          :title="t(historyVisible ? 'assistantChat.hideHistory' : 'assistantChat.history')"
          :aria-label="t(historyVisible ? 'assistantChat.hideHistory' : 'assistantChat.history')"
          :aria-expanded="historyVisible"
          aria-controls="chat-history"
          @click="toggleHistory"
        >
          <PanelLeftClose v-if="historyVisible" aria-hidden="true" /><PanelLeftOpen
            v-else
            aria-hidden="true"
          />
        </Button>
        <h1
          id="chat-title"
          class="min-w-0 flex-1 truncate text-sm font-semibold"
          :class="{ 'max-sm:sr-only': subjectId && welcome && !subjectBlocked }"
          :title="switching ? undefined : title"
        >
          {{ switching ? t("assistantChat.title") : title }}
        </h1>
        <RouterLink
          v-if="subjectId && !subjectBlocked && subject.data.value && !switching"
          :to="{ path: '/subjects/' + encodeURIComponent(subjectId) }"
          class="inline-flex max-w-[45%] min-w-0 items-center gap-1.5 rounded-md px-1 py-1 text-sm text-brand-link hover:underline focus-visible:outline-2 focus-visible:outline-ring"
          :class="{ 'max-sm:max-w-none max-sm:flex-1': welcome }"
          :title="t('assistantChat.subjectScope', { name: subject.data.value.name })"
        >
          <BookOpen :size="16" :stroke-width="1.75" class="shrink-0" aria-hidden="true" />
          <span class="truncate">{{
            t("assistantChat.subjectScope", { name: subject.data.value.name })
          }}</span>
        </RouterLink>
        <Button
          v-if="!historyVisible && (!welcome || subjectId)"
          type="button"
          size="sm"
          variant="outline"
          :disabled="busy || loading"
          @click="startNew"
        >
          <Plus aria-hidden="true" />{{ t("assistantChat.newChat") }}
        </Button>
      </template>

      <Empty v-if="unavailable" role="status">
        <EmptyTitle>{{ t("assistantChat.unavailable") }}</EmptyTitle>
        <EmptyContent class="flex-row justify-center">
          <Button variant="outline" @click="loadAttempt++">{{ t("common.refresh") }}</Button>
          <Button @click="startNew">{{ t("assistantChat.newChat") }}</Button>
        </EmptyContent>
      </Empty>
      <template v-else>
        <ChatTranscript
          v-if="!welcome"
          :key="transcriptRevision"
          :turns="visibleTurns"
          :target-question="selectedQuestion?.sessionId === current ? selectedQuestion : undefined"
          :busy="busy"
          :loading="loading || switching"
          active-tool=""
          :trace="trace"
          :draft="draft"
          :in-flight="inFlight"
          :notice="runningConversation ? 'busyElsewhere' : notice"
          :failures="failures"
          :turns-locked="!!runningConversation || subjectBlocked || serviceBlocked"
          :rerunning="rerunning"
          :rerun-results="rerunResults"
          :feedback-pending="feedbackPending"
          :gap-report-pending="gapReportPending"
          :gap-reported="gapReported"
          :queries-disabled="!mcpEnabled || subjectBlocked"
          content-class="mx-auto w-[var(--chat-content-width)] gap-6 px-0 py-6"
          full-page
          @rerun="rerun"
          @copy="copyReply"
          @edit="openEditor"
          @retry="retry"
          @feedback="feedback"
          @report-gap="openGapReport"
          @preview="openPreview"
        />
        <Empty v-if="subjectBlocked" role="status" :class="{ 'flex-none md:p-6': !welcome }">
          <EmptyTitle>{{
            t(subject.isFetching.value ? "common.loading" : "assistantChat.subjectUnavailable")
          }}</EmptyTitle>
          <EmptyContent v-if="!subject.isFetching.value" class="flex-row flex-wrap justify-center">
            <Button variant="outline" @click="subject.refetch()">{{ t("common.refresh") }}</Button>
            <Button variant="link" @click="startNew">{{ t("assistantChat.newChat") }}</Button>
          </EmptyContent>
        </Empty>
        <Empty v-else-if="itemState" role="status">
          <EmptyTitle>{{
            t(itemState === "loading" ? "common.loading" : "assistantChat.questionItemUnavailable")
          }}</EmptyTitle>
          <EmptyContent v-if="itemState === 'failed'" class="flex-row flex-wrap justify-center">
            <Button v-if="!entry?.invalid" variant="outline" @click="loadAttempt++">{{
              t("common.refresh")
            }}</Button>
            <Button v-if="subjectId" variant="link" as-child>
              <RouterLink :to="{ path: '/chat', query: { subject: subjectId } }">{{
                t("assistantChat.askSubject")
              }}</RouterLink>
            </Button>
            <Button v-else variant="link" @click="startNew">{{
              t("assistantChat.newChat")
            }}</Button>
          </EmptyContent>
        </Empty>
        <Empty v-else-if="serviceBlocked" role="status" :class="{ 'flex-none md:p-6': !welcome }">
          <EmptyTitle>{{
            t(
              checkingService
                ? "assistantChat.checkingService"
                : "assistantChat.requestedServiceUnavailable",
            )
          }}</EmptyTitle>
          <EmptyContent v-if="!checkingService" class="flex-row flex-wrap justify-center">
            <Button variant="outline" @click="linkAttempt++">{{ t("common.refresh") }}</Button>
            <Button variant="link" @click="continueWithoutService">{{
              t("assistantChat.continueWithoutService")
            }}</Button>
          </EmptyContent>
        </Empty>
        <ChatWelcome
          v-else
          :active="welcome"
          :name="auth.user?.display_name || auth.user?.name"
          :subject-name="subjectId ? subject.data.value?.name : undefined"
          :options-pending="subjectOptionsPending"
          :definition="!!requestedItem"
          :has-services="mcpEnabled && !!services.data.value?.length"
          :service-selected="!!activeServiceId"
          @select="commandInput?.insertPrompt($event)"
        >
          <div class="chat-composer">
            <div
              v-if="runningConversation && followFailed"
              role="status"
              class="flex items-center gap-2 text-xs"
            >
              {{ t("common.loadFailed") }}
              <Button type="button" size="sm" variant="link" @click="retryFollow">{{
                t("common.refresh")
              }}</Button>
            </div>
            <ChatComposer
              :key="composerRevision"
              :busy="busy"
              :loading="loading || switching || !!runningConversation"
              :submit-disabled="subjectOptionsPending"
              :input="input"
              @send="!runningConversation && !subjectOptionsPending && send(false, $event)"
              @stop="stop"
            >
              <template #textarea>
                <ChatCommandTextarea
                  ref="commandInput"
                  :disabled="busy || loading || switching"
                  :commands-enabled="commandsEnabled"
                  :mentions-enabled="mcpEnabled && !subjectOptionsPending"
                  :services="services.data.value ?? []"
                  @mention="activeServiceId = $event"
                  @draft="input = $event"
                />
              </template>
              <template #tools>
                <div class="flex min-w-0 flex-1 items-center gap-1" @click.stop>
                  <ChatRequestOptions
                    v-model:model-id="modelId"
                    v-model:reasoning-effort="reasoningEffort"
                    v-model:service-id="activeServiceId"
                    :models="models"
                    :effective-model="effectiveModel"
                    :mcp-enabled="mcpEnabled"
                    :services="services.data.value ?? []"
                    :loading-services="services.isPending.value"
                    :failed-services="services.isError.value || retryingOptions === 'services'"
                    :failed-capabilities="
                      capabilities.isError.value || retryingOptions === 'capabilities'
                    "
                    :reloading="!!retryingOptions"
                    :disabled="busy || loading || switching"
                    @reload="reloadOptions"
                  />
                  <Button
                    v-if="commandsEnabled"
                    type="button"
                    variant="ghost"
                    size="icon"
                    class="max-md:size-10"
                    :disabled="busy || loading || switching"
                    :aria-label="t('assistantChat.commandMenu')"
                    :title="t('assistantChat.commandMenu')"
                    @click="commandInput?.openCommands()"
                  >
                    <kbd
                      class="inline-flex h-5 min-w-5 items-center justify-center rounded border border-[var(--stroke-default)] bg-[var(--surface-subtle)] px-1 font-mono text-xs leading-none text-muted-foreground"
                      aria-hidden="true"
                      >/</kbd
                    >
                  </Button>
                </div>
              </template>
            </ChatComposer>
          </div>
        </ChatWelcome>
      </template>
    </ConversationPane>
    <template #preview>
      <aside
        v-if="artifact"
        ref="artifactRegion"
        class="chat-preview"
        tabindex="-1"
        :aria-label="t('assistantChat.artifactPreview')"
        @keydown.esc.stop="closePreview"
      >
        <ChatArtifactPanel :artifact="artifact" @close="closePreview" />
      </aside>
    </template>
    <template #overlays>
      <Dialog v-model:open="editorOpen">
        <DialogContent class="w-[min(36rem,92vw)]">
          <DialogHeader
            ><DialogTitle>{{ t("assistantChat.editTurn") }}</DialogTitle>
            <DialogDescription v-if="replacedCount">{{
              t("assistantChat.replaceWarning", { count: replacedCount })
            }}</DialogDescription>
            <DialogDescription v-else class="sr-only">{{
              t("assistantChat.resend")
            }}</DialogDescription>
          </DialogHeader>
          <Textarea
            v-model="editedText"
            :aria-label="t('assistantChat.message')"
            :rows="5"
            maxlength="8000"
          />
          <DialogFooter>
            <Button type="button" variant="outline" @click="editorOpen = false">{{
              t("common.cancel")
            }}</Button>
            <Button
              type="button"
              :disabled="busy || !editedText.trim() || editedText.trim() === editTarget?.message"
              @click="resend"
            >
              {{ t(replacedCount ? "assistantChat.replaceConfirm" : "assistantChat.resend") }}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>
      <ChatFeedbackDialog
        v-model="feedbackDialogOpen"
        :mode="feedbackDialogMode"
        :pending="feedbackDialogPending"
        @submit="submitFeedbackDialog"
      />
    </template>
  </ConversationWorkspaceShell>
</template>

<style scoped>
.chat-history {
  min-height: 0;
}
@media (width > 960px) {
  .chat-history {
    border-inline-end: 1px solid var(--stroke-default);
  }
}

.chat-main {
  --chat-content-width: min(48rem, 100% - 2 * var(--workspace-gutter));
  background: var(--surface-default);
}

.chat-composer {
  container-type: inline-size;
  width: var(--chat-content-width);
  margin-inline: auto;
  padding-block: 8px max(20px, env(safe-area-inset-bottom));
}
.chat-composer :deep([data-slot="input-group"]) {
  overflow: visible;
  border-radius: var(--radius-panel);
  border-color: var(--stroke-strong);
  background: var(--surface-default);
  box-shadow: none;
  transition: border-color var(--xiaoai-motion);
}
.chat-composer :deep([data-slot="input-group"]):hover {
  border-color: var(--brand-light-5);
}
.chat-composer :deep([data-slot="input-group"]):focus-within {
  border-color: var(--focus-ring);
  outline: 1px solid var(--focus-ring);
}
.chat-composer :deep([data-slot="input-group"] textarea) {
  min-height: 76px;
  padding: 16px 16px 4px;
  color: var(--ink-primary);
}
.chat-composer :deep([data-slot="input-group"] textarea::placeholder) {
  color: var(--ink-muted);
}
.chat-composer :deep([data-slot="input-group-addon"][data-align="block-end"]) {
  padding: 8px 12px 12px;
}
@media (width > 960px) {
  .chat-main {
    --chat-content-width: min(clamp(48rem, 50vw, 56rem), 100% - 2 * var(--workspace-gutter));
  }
}

.chat-preview {
  min-width: 0;
  min-height: 0;
  padding: 0.75rem;
  border-left: 1px solid var(--stroke-default);
  background: var(--surface-default);
}

@media (max-width: 1279px) {
  .chat-preview {
    position: absolute;
    /* Above the conversation's sticky code-block headers (z-index 5). */
    z-index: 30;
    inset: 0;
    border-left: 0;
  }
}

@media (max-width: 960px) {
  .chat-history:not(.is-open),
  .chat-main.history-open {
    display: none;
  }
}
</style>
