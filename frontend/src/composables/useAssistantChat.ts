import { computed, onUnmounted, ref } from "vue";
import { useI18n } from "vue-i18n";
import { confirm } from "./confirm";
import {
  cancelAssistantTurn,
  createAssistantConversation,
  decideAssistantProposal,
  deleteAssistantConversation,
  readAssistantConversation,
  renameAssistantConversation,
  rerunAssistantQuery,
  streamAssistantTurn,
  type AssistantBehaviorScope,
  type AssistantContext,
  type AssistantConversation,
  type AssistantProposal,
  type AssistantReasoningEffort,
  type AssistantRerun,
  type AssistantToolEvent,
  type AssistantTurn,
} from "~/api/assistantChat";
import { normalizeError, notifyError } from "~/api/http";

interface Options {
  context: () => AssistantContext | undefined;
  historyChanged: () => void;
  conversationCreated?: (id: string) => void;
  conversationDeleted?: () => void;
  discardDraft?: (id: string) => void;
  traceEnabled?: boolean;
  modelOptions?: () => { model_id?: string; reasoning_effort?: AssistantReasoningEffort };
  mode: AssistantBehaviorScope;
}

export function useAssistantChat(options: Options) {
  const { t } = useI18n();
  const composerRevision = ref(0);
  const transcriptRevision = ref(0);
  const conversations = ref<AssistantConversation[]>([]);
  const current = ref<string>();
  const currentTitle = ref<string | null>(null);
  const turns = ref<AssistantTurn[]>([]);
  const input = ref("");
  const draft = ref("");
  const activeTool = ref("");
  const trace = ref<{ reasoning: string; tools: AssistantToolEvent[] }>({
    reasoning: "",
    tools: [],
  });
  const pendingIndex = ref<number>();
  const visibleTurns = computed(() =>
    pendingIndex.value === undefined ? turns.value : turns.value.slice(0, pendingIndex.value),
  );
  const inFlight = ref("");
  const busy = ref(false);
  const loading = ref(false);
  const notice = ref("");
  const proposalBusy = ref(new Set<string>());
  const conflicts = ref(new Set<string>());
  const rerunning = ref(new Set<string>());
  const rerunResults = ref<Record<string, AssistantRerun>>({});
  let stopCurrent: (() => void) | undefined;
  let reading: AbortSignal | undefined;
  let stopped = false;
  async function resume(id: string, signal?: AbortSignal) {
    if (busy.value || (loading.value && !reading?.aborted)) return;
    reading = signal;
    loading.value = true;
    try {
      const detail = await readAssistantConversation(id, signal);
      if (signal?.aborted) return;
      turns.value = detail.turns;
      rerunResults.value = {};
      current.value = id;
      currentTitle.value = detail.conversation.title;
      notice.value = "";
      input.value = "";
      composerRevision.value++;
      transcriptRevision.value++;
      return true;
    } catch (error) {
      if (!signal) notifyError(error, t("common.loadFailed"));
    } finally {
      if (reading === signal) {
        reading = undefined;
        loading.value = false;
      }
    }
  }

  function newChat(resetDraft = false) {
    if (busy.value || (loading.value && !reading?.aborted)) return;
    current.value = undefined;
    currentTitle.value = null;
    turns.value = [];
    rerunResults.value = {};
    input.value = "";
    notice.value = "";
    if (resetDraft) composerRevision.value++;
    transcriptRevision.value++;
    return true;
  }

  async function editConversation(item: AssistantConversation, remove: boolean) {
    if (busy.value || loading.value) return;
    try {
      if (remove) {
        const accepted = await confirm({
          title: t("assistantChat.delete"),
          description: t("assistantChat.deleteWarning"),
          confirmText: t("common.delete"),
          tone: "danger",
        });
        if (!accepted) return;
        await deleteAssistantConversation(item.id);
        options.discardDraft?.(item.id);
        if (current.value === item.id && newChat(!!options.conversationDeleted)) {
          options.conversationDeleted?.();
        }
      } else {
        const title = ref(item.title || "");
        const error = computed(() =>
          title.value.trim() && title.value.trim().length <= 120
            ? ""
            : t("assistantChat.titleInvalid"),
        );
        const accepted = await confirm({
          title: t("assistantChat.rename"),
          input: { label: t("assistantChat.titleLabel"), model: title, error },
        });
        if (!accepted) return;
        const updated = await renameAssistantConversation(item.id, title.value.trim());
        if (current.value === item.id) currentTitle.value = updated.title;
      }
      options.historyChanged();
    } catch (error) {
      notifyError(error, t("common.operationFailed"));
    }
  }

  async function send(retry = false, prompt = input.value, turnId?: string) {
    const message = prompt.trim();
    if (busy.value || loading.value || (!retry && !message) || (retry && !current.value)) return;
    const target = turnId === undefined ? -1 : turns.value.findIndex((turn) => turn.id === turnId);
    if (turnId !== undefined && target < 0) return;
    const previousCount = turns.value.length;
    const context = !retry && turnId === undefined ? options.context() : undefined;
    const modelOptions = options.modelOptions?.();
    const controller = new AbortController();
    busy.value = true;
    stopCurrent = () => controller.abort();
    stopped = false;
    notice.value = "";
    if (target >= 0) {
      pendingIndex.value = target;
      inFlight.value = retry ? turns.value[target]!.message : message;
    } else if (!retry) {
      input.value = "";
      inFlight.value = message;
    }
    let id = current.value;
    let readyDeadline: ReturnType<typeof setTimeout> | undefined;
    let stopDeadline: ReturnType<typeof setTimeout> | undefined;
    let canceling: Promise<void> | undefined;
    try {
      if (!id) {
        const created = await createAssistantConversation(options.mode, controller.signal);
        controller.signal.throwIfAborted();
        id = current.value = created.id;
        currentTitle.value = created.title;
        options.conversationCreated?.(created.id);
        conversations.value = [created, ...conversations.value];
      }
      const conversationId = id;
      // Wait briefly for the owned attempt ID; abort the connection if no ID arrives.
      readyDeadline = setTimeout(() => controller.abort(), 15_000);
      stopCurrent = () => {
        stopDeadline = setTimeout(() => controller.abort(), 2_000);
      };
      const result = await streamAssistantTurn(
        retry
          ? { conversation_id: id, retry: true, turn_id: turnId, ...modelOptions }
          : {
              conversation_id: id,
              message,
              context,
              turn_id: turnId,
              ...modelOptions,
            },
        controller,
        (delta) => {
          activeTool.value = "";
          draft.value += delta;
        },
        (tool) => {
          activeTool.value = tool;
        },
        {
          onReady: (attemptId) => {
            clearTimeout(readyDeadline);
            clearTimeout(stopDeadline);
            stopCurrent = () => {
              canceling = cancelAssistantTurn(conversationId, attemptId).catch((error) => {
                notifyError(error, t("common.operationFailed"));
              });
              controller.abort();
            };
            if (stopped) stopCurrent();
          },
          ...(options.traceEnabled && {
            onReasoning: (text: string) => {
              trace.value.reasoning += text;
            },
            onToolEvent: (event: AssistantToolEvent) => {
              const index = trace.value.tools.findIndex(({ id }) => id === event.id);
              if (index < 0) trace.value.tools.push(event);
              else
                trace.value.tools[index] = {
                  ...event,
                  arguments: event.arguments ?? trace.value.tools[index]?.arguments,
                };
            },
          }),
        },
      );
      turns.value = [
        ...(target >= 0
          ? turns.value.slice(0, target)
          : turns.value.filter((turn) => turn.id !== result.turn.id)),
        result.turn,
      ];
      if (!result.llm_configured) notice.value = "notConfigured";
    } catch (error) {
      await canceling;
      notice.value = stopped
        ? "stopped"
        : options.traceEnabled && normalizeError(error).status === 409
          ? "busyElsewhere"
          : "turnFailed";
      if (id) {
        try {
          const detail = await readAssistantConversation(id);
          currentTitle.value = detail.conversation.title;
          turns.value = detail.turns.map((turn) => {
            const previous = turns.value.find((item) => item.id === turn.id);
            if (previous && turn.artifacts.queries[0]?.id === previous.artifacts.queries[0]?.id) {
              turn.artifacts.results = previous.artifacts.results;
            }
            return turn;
          });
          if (!retry && target < 0 && detail.turns[previousCount]?.message !== message)
            restoreInput(message);
        } catch {
          if (!retry && target < 0) restoreInput(message);
        }
      } else if (!retry && target < 0) restoreInput(message);
    } finally {
      clearTimeout(readyDeadline);
      clearTimeout(stopDeadline);
      stopCurrent = undefined;
      pendingIndex.value = undefined;
      busy.value = false;
      draft.value = "";
      activeTool.value = "";
      inFlight.value = "";
      trace.value = { reasoning: "", tools: [] };
      options.historyChanged();
    }
  }

  function stop() {
    if (!stopCurrent || stopped) return;
    stopped = true;
    stopCurrent();
  }

  async function decide(proposal: AssistantProposal, action: "apply" | "reject", secret?: string) {
    if (proposalBusy.value.has(proposal.id) || proposal.status !== "PENDING") return false;
    proposalBusy.value.add(proposal.id);
    try {
      const saved = await decideAssistantProposal(proposal.id, action, secret);
      Object.assign(proposal, saved);
      conflicts.value.delete(proposal.id);
      return true;
    } catch (error) {
      const failure = normalizeError(error);
      if (failure.status === 409) {
        conflicts.value.add(proposal.id);
        return false;
      }
      // The server keeps a rejected apply's reason on the proposal; mirror it so the card shows it now.
      const rejected = failure.kind === "http" && failure.status < 500 && failure.serverMessage;
      if (action === "apply" && rejected) {
        proposal.last_error = `${failure.code ?? "APPLY_FAILED"}: ${failure.serverMessage}`;
      }
      notifyError(error, t("common.operationFailed"));
      return false;
    } finally {
      proposalBusy.value.delete(proposal.id);
    }
  }

  async function rerun(turnId: string, queryId: string) {
    const id = current.value;
    if (!id) return;
    rerunning.value.add(queryId);
    try {
      const results = await rerunAssistantQuery(id, turnId, queryId);
      if (current.value === id) rerunResults.value[queryId] = { results, denied: false };
    } catch (error) {
      if (normalizeError(error).code === "MS030") {
        if (current.value === id) rerunResults.value[queryId] = { results: [], denied: true };
        return;
      }
      notifyError(error, t("common.operationFailed"));
    } finally {
      rerunning.value.delete(queryId);
    }
  }

  function restoreInput(message: string) {
    input.value = message;
    composerRevision.value++;
  }

  onUnmounted(stop);

  return {
    activeTool,
    trace,
    transcriptRevision,
    busy,
    composerRevision,
    conflicts,
    conversations,
    current,
    currentTitle,
    draft,
    inFlight,
    input,
    loading,
    notice,
    proposalBusy,
    rerunResults,
    rerunning,
    turns,
    visibleTurns,
    decide,
    editConversation,
    newChat,
    resume,
    rerun,
    send,
    stop,
  };
}
