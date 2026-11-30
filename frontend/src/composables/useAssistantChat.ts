import { onUnmounted, ref } from "vue";
import { useI18n } from "vue-i18n";
import { ElMessageBox } from "element-plus";
import {
  cancelAssistantTurn,
  createAssistantConversation,
  decideAssistantProposal,
  deleteAssistantConversation,
  readAssistantConversation,
  renameAssistantConversation,
  rerunAssistantQuery,
  streamAssistantTurn,
  type AssistantContext,
  type AssistantConversation,
  type AssistantProposal,
  type AssistantResult,
  type AssistantTurn,
} from "~/api/assistantChat";
import { normalizeError, notifyError } from "~/api/http";

interface Options {
  context: () => AssistantContext | undefined;
  historyChanged: () => void;
  conversationCreated?: (id: string) => void;
  conversationDeleted?: () => void;
}

export function useAssistantChat(options: Options) {
  const { t } = useI18n();
  const composerRevision = ref(0);
  const conversations = ref<AssistantConversation[]>([]);
  const current = ref<string>();
  const turns = ref<AssistantTurn[]>([]);
  const input = ref("");
  const draft = ref("");
  const activeTool = ref("");
  const inFlight = ref("");
  const busy = ref(false);
  const loading = ref(false);
  const notice = ref("");
  const proposalBusy = ref(new Set<string>());
  const conflicts = ref(new Set<string>());
  const rerunning = ref(new Set<string>());
  const rerunResults = ref<Record<string, AssistantResult[]>>({});
  let active: AbortController | undefined;
  let canceling: Promise<void> | undefined;
  let stopped = false;
  async function resume(id: string) {
    if (busy.value || loading.value) return;
    loading.value = true;
    try {
      turns.value = (await readAssistantConversation(id)).turns;
      rerunResults.value = {};
      current.value = id;
      notice.value = "";
      input.value = "";
      composerRevision.value++;
      return true;
    } catch (error) {
      notifyError(error, t("common.loadFailed"));
    } finally {
      loading.value = false;
    }
  }

  function newChat() {
    if (busy.value || loading.value) return;
    current.value = undefined;
    turns.value = [];
    rerunResults.value = {};
    input.value = "";
    notice.value = "";
    return true;
  }

  async function editConversation(item: AssistantConversation, remove: boolean) {
    if (busy.value || loading.value) return;
    try {
      if (remove) {
        await ElMessageBox.confirm(t("assistantChat.deleteWarning"), t("assistantChat.delete"), {
          type: "warning",
        });
        await deleteAssistantConversation(item.id);
        if (current.value === item.id && newChat()) {
          options.conversationDeleted?.();
        }
      } else {
        const { value } = await ElMessageBox.prompt(
          t("assistantChat.titleLabel"),
          t("assistantChat.rename"),
          {
            inputValue: item.title || "",
            inputPattern: /^\s*\S.{0,119}$/s,
            inputErrorMessage: t("assistantChat.titleInvalid"),
          },
        );
        await renameAssistantConversation(item.id, value.trim());
      }
      options.historyChanged();
    } catch (error) {
      if (error !== "cancel" && error !== "close") notifyError(error, t("common.operationFailed"));
    }
  }

  async function send(retry = false, prompt = input.value) {
    const message = prompt.trim();
    if (busy.value || loading.value || (!retry && !message) || (retry && !current.value)) return;
    const context = options.context();
    const controller = new AbortController();
    busy.value = true;
    active = controller;
    stopped = false;
    notice.value = "";
    if (!retry) {
      input.value = "";
      inFlight.value = message;
    }
    let id = current.value;
    try {
      if (!id) {
        const created = await createAssistantConversation();
        id = current.value = created.id;
        options.conversationCreated?.(created.id);
        conversations.value = [created, ...conversations.value];
      }
      if (controller.signal.aborted) throw new Error();
      const result = await streamAssistantTurn(
        retry ? { conversation_id: id, retry: true } : { conversation_id: id, message, context },
        controller,
        (delta) => {
          activeTool.value = "";
          draft.value += delta;
        },
        (tool) => {
          activeTool.value = tool;
        },
      );
      turns.value = [...turns.value.filter((turn) => turn.id !== result.turn.id), result.turn];
      if (!result.llm_configured) notice.value = "notConfigured";
    } catch {
      await canceling;
      notice.value = stopped ? "stopped" : "turnFailed";
      if (id) {
        try {
          const detail = await readAssistantConversation(id);
          turns.value = detail.turns.map((turn) => {
            const previous = turns.value.find((item) => item.id === turn.id);
            if (previous && turn.artifacts.queries[0]?.id === previous.artifacts.queries[0]?.id) {
              turn.artifacts.results = previous.artifacts.results;
            }
            return turn;
          });
          if (!retry && !detail.turns.some((turn) => turn.message === message))
            restoreInput(message);
        } catch {
          if (!retry) restoreInput(message);
        }
      } else if (!retry) restoreInput(message);
    } finally {
      active = undefined;
      canceling = undefined;
      busy.value = false;
      draft.value = "";
      activeTool.value = "";
      inFlight.value = "";
      options.historyChanged();
    }
  }

  function stop() {
    if (!active || active.signal.aborted) return;
    stopped = true;
    if (current.value)
      canceling = cancelAssistantTurn(current.value).catch((error) => {
        notifyError(error, t("common.operationFailed"));
      });
    active.abort();
  }

  async function decide(proposal: AssistantProposal, action: "apply" | "reject") {
    proposalBusy.value.add(proposal.id);
    try {
      const saved = await decideAssistantProposal(proposal.id, action);
      Object.assign(proposal, saved);
      conflicts.value.delete(proposal.id);
    } catch (error) {
      if (normalizeError(error).status === 409) conflicts.value.add(proposal.id);
      else notifyError(error, t("common.operationFailed"));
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
      if (current.value === id) rerunResults.value[queryId] = results;
    } catch (error) {
      notifyError(error, t("common.operationFailed"));
    } finally {
      rerunning.value.delete(queryId);
    }
  }

  function restoreInput(message: string) {
    input.value = message;
    composerRevision.value++;
  }

  onUnmounted(() => active?.abort());

  return {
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
  };
}
