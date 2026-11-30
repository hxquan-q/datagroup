<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from "vue";
import { RouterLink, useRoute, useRouter } from "vue-router";
import { useI18n } from "vue-i18n";
import { ElMessageBox } from "element-plus";
import {
  History,
  Link,
  MessageCircleMore,
  Paperclip,
  Pencil,
  Plus,
  RotateCcw,
  Settings,
  Sparkles,
  Square,
  Trash2,
  X,
} from "@lucide/vue";
import {
  assistantAccess,
  cancelAssistantTurn,
  createAssistantConversation,
  decideAssistantProposal,
  deleteAssistantConversation,
  listAssistantConversations,
  readAssistantConversation,
  renameAssistantConversation,
  streamAssistantTurn,
  rerunAssistantQuery,
  type AssistantConversation,
  type AssistantProposal,
  type AssistantResult,
  type AssistantTurn,
} from "~/api/assistantChat";
import { normalizeError, notifyError } from "~/api/http";
import { previewAssistant, applyAssistantItem, type AssistantDraftItem } from "~/api/assistant";
import {
  Confirmation,
  ConfirmationAccepted,
  ConfirmationAction,
  ConfirmationActions,
  ConfirmationRejected,
  ConfirmationRequest,
  ConfirmationTitle,
} from "~/components/ai-elements/confirmation";
import { listSubjects, type SubjectVO } from "~/api/subject";
import {
  Conversation,
  ConversationContent,
  ConversationEmptyState,
  ConversationScrollButton,
} from "~/components/ai-elements/conversation";
import { Message, MessageContent, MessageResponse } from "~/components/ai-elements/message";
import { Suggestion, Suggestions } from "~/components/ai-elements/suggestion";
import { Loader } from "~/components/ai-elements/loader";
import {
  PromptInput,
  PromptInputBody,
  PromptInputFooter,
  PromptInputSubmit,
  PromptInputTextarea,
} from "~/components/ai-elements/prompt-input";
import AssistantQueryResult from "./AssistantQueryResult.vue";
import { assistantPage, assistantSourcePath } from "./assistantRoute";

const { t } = useI18n();
const route = useRoute();
const router = useRouter();
const isAdmin = ref(false);
assistantAccess()
  .then((result) => {
    isAdmin.value = result.admin;
  })
  .catch(() => {});
const composerRevision = ref(0);
const page = computed(() => assistantPage(route.path, route.params));
const prompts = computed(() =>
  page.value.kind === "general"
    ? ["suggestion1", "suggestion2", "suggestion3"]
    : [`prompts.${page.value.kind}.first`, `prompts.${page.value.kind}.second`],
);
const open = ref(false);
const showHistory = ref(false);
const conversations = ref<AssistantConversation[]>([]);
const current = ref<string>();
const turns = ref<AssistantTurn[]>([]);
const input = ref("");
const draft = ref("");
const activeTool = ref("");
const inFlight = ref("");
const busy = ref(false);
const loading = ref(false);
const historyFailed = ref(false);
const notice = ref("");
const proposalBusy = ref(new Set<string>());
const conflicts = ref(new Set<string>());
const rerunning = ref(new Set<string>());
const rerunResults = ref<Record<string, AssistantResult[]>>({});
let active: AbortController | undefined;
let canceling: Promise<void> | undefined;
let stopped = false;
const title = computed(
  () =>
    conversations.value.find((item) => item.id === current.value)?.title ||
    t("assistantChat.untitled"),
);

async function loadHistory() {
  try {
    conversations.value = await listAssistantConversations();
    historyFailed.value = false;
  } catch (error) {
    historyFailed.value = true;
    notifyError(error, t("common.loadFailed"));
  }
}

watch(open, (value) => {
  if (value) void loadHistory();
});
onUnmounted(() => active?.abort());

async function resume(id: string) {
  if (busy.value || loading.value) return;
  loading.value = true;
  try {
    turns.value = (await readAssistantConversation(id)).turns;
    rerunResults.value = {};
    current.value = id;
    notice.value = "";
    input.value = "";
    showHistory.value = false;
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
  showHistory.value = false;
}

async function editConversation(item: AssistantConversation, remove: boolean) {
  if (busy.value || loading.value) return;
  try {
    if (remove) {
      await ElMessageBox.confirm(t("assistantChat.deleteWarning"), t("assistantChat.delete"), {
        type: "warning",
      });
      await deleteAssistantConversation(item.id);
      if (current.value === item.id) newChat();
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
    await loadHistory();
  } catch (error) {
    if (error !== "cancel" && error !== "close") notifyError(error, t("common.operationFailed"));
  }
}

async function send(retry = false, prompt = input.value) {
  const message = prompt.trim();
  if (busy.value || loading.value || (!retry && !message) || (retry && !current.value)) return;
  const context = page.value.context;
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
        if (!retry && !detail.turns.some((turn) => turn.message === message)) restoreInput(message);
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
    void loadHistory();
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

function proposalState(proposal: AssistantProposal) {
  return proposal.status === "PENDING"
    ? ("approval-requested" as const)
    : ("output-available" as const);
}

function proposalApproval(proposal: AssistantProposal) {
  if (proposal.status === "PENDING") return { id: proposal.id };
  return { id: proposal.id, approved: proposal.status === "APPLIED" };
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

const dictDialog = ref(false);
const dictBusy = ref(false);
const dictBase64 = ref("");
const dictFileName = ref("");
const dictSubject = ref("");
const dictInstructions = ref("");
const dictItems = ref<(AssistantDraftItem & { applied?: boolean; ignored?: boolean })[]>([]);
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
  const buffer = await file.arrayBuffer();
  const bytes = new Uint8Array(buffer);
  let binary = "";
  for (const chunk of bytes) binary += String.fromCharCode(chunk);
  dictBase64.value = btoa(binary);
  dictFileName.value = file.name;
  dictDialog.value = true;
  if (!dictSubjects.value.length) {
    try {
      dictSubjects.value = (await listSubjects(1, 100)).data ?? [];
    } catch {
      dictSubjects.value = [];
    }
  }
}

async function generateDictDraft() {
  if (!dictSubject.value || dictBusy.value) return;
  dictBusy.value = true;
  try {
    const resp = await previewAssistant(
      dictSubject.value,
      dictBase64.value,
      dictInstructions.value,
    );
    dictItemsSubject.value = dictSubject.value;
    dictItems.value = resp.items.map((item) => ({ ...item }));
    dictDialog.value = false;
    if (!resp.items.length) notifyError(new Error("empty"), t("assistant.empty"));
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    dictBusy.value = false;
  }
}

const dictItemsSubject = ref("");
const dictApplying = ref(false);

async function applyDictItem(item: AssistantDraftItem & { applied?: boolean; ignored?: boolean }) {
  if (item.applied || item.ignored || dictApplying.value) return;
  try {
    if (item.current_value) {
      await ElMessageBox.confirm(t("assistant.confirmChange"), t("assistant.apply"), {
        type: "warning",
      });
    }
  } catch {
    return;
  }
  dictApplying.value = true;
  try {
    await applyAssistantItem(dictItemsSubject.value, item);
    item.applied = true;
    for (const sibling of dictItems.value) {
      if (
        sibling !== item &&
        !sibling.applied &&
        sibling.target_key === item.target_key &&
        sibling.field === item.field
      ) {
        sibling.current_value = item.suggested_value;
      }
    }
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    dictApplying.value = false;
  }
}

function ignoreDictItem(item: AssistantDraftItem & { ignored?: boolean }) {
  item.ignored = true;
}

function openSettings() {
  open.value = false;
  void router.push("/settings/assistant");
}
</script>

<template>
  <div class="floating-assistant">
    <transition name="fade-scale">
      <div v-if="open" class="chat-panel" role="dialog" :aria-label="t('assistantChat.title')">
        <div class="chat-header">
          <div class="min-w-0">
            <div class="font-semibold text-[15px]">{{ t("assistantChat.title") }}</div>
            <div v-if="current" class="truncate text-xs text-muted-foreground">{{ title }}</div>
          </div>
          <div class="flex items-center gap-1 shrink-0">
            <el-button
              link
              :disabled="busy || loading"
              :aria-label="t('assistantChat.newChat')"
              @click="newChat"
            >
              <Plus :size="16" />
            </el-button>
            <el-button
              link
              :aria-label="t('assistantChat.history')"
              :aria-expanded="showHistory"
              @click="
                showHistory = !showHistory;
                loadHistory();
              "
            >
              <History :size="16" />
            </el-button>
            <el-button
              v-if="isAdmin"
              link
              :aria-label="t('assistantChat.settings')"
              @click="openSettings"
            >
              <Settings :size="16" />
            </el-button>
            <el-button link :aria-label="t('assistantChat.close')" @click="open = false">
              <X :size="16" />
            </el-button>
          </div>
        </div>

        <div v-if="showHistory" class="history-panel">
          <el-button v-if="historyFailed" link type="primary" @click="loadHistory">{{
            t("common.refresh")
          }}</el-button>
          <div v-else-if="!conversations.length" class="p-4 text-[13px] text-muted-foreground">
            {{ t("assistantChat.noSessions") }}
          </div>
          <div v-for="item in conversations" :key="item.id" class="history-row">
            <button
              type="button"
              :disabled="busy || loading"
              class="cursor-pointer flex-1 truncate text-left text-[13px]"
              :aria-current="current === item.id ? 'true' : undefined"
              @click="resume(item.id)"
            >
              {{ item.title || t("assistantChat.untitled") }}
            </button>
            <el-button
              link
              :disabled="busy || loading"
              :aria-label="t('assistantChat.rename')"
              @click="editConversation(item, false)"
            >
              <Pencil :size="14" />
            </el-button>
            <el-button
              link
              type="danger"
              :disabled="busy || loading"
              :aria-label="t('assistantChat.delete')"
              @click="editConversation(item, true)"
            >
              <Trash2 :size="14" />
            </el-button>
          </div>
        </div>

        <template v-else>
          <Conversation v-loading="loading" class="flex-1 min-h-0">
            <ConversationContent>
              <ConversationEmptyState v-if="!turns.length && !busy">
                <div class="flex flex-col items-center gap-2 px-6 py-10 text-center">
                  <div
                    class="w-11 h-11 rounded-xl bg-[var(--ep-color-primary-light-9)] flex items-center justify-center"
                  >
                    <Sparkles :size="20" class="text-[var(--ep-color-primary)]" />
                  </div>
                  <p class="text-sm font-semibold">{{ t("assistantChat.emptyTitle") }}</p>
                  <p class="text-[13px] text-muted-foreground leading-relaxed max-w-[300px]">
                    {{ t("assistantChat.empty") }}
                  </p>
                </div>
              </ConversationEmptyState>

              <template v-for="turn in turns" :key="turn.id">
                <Message from="user"
                  ><MessageContent>{{ turn.message }}</MessageContent></Message
                >
                <Message v-if="turn.reply" from="assistant">
                  <MessageContent><MessageResponse :content="turn.reply" /></MessageContent>
                </Message>
                <p
                  v-if="turn.status === 'FAILED' && !busy && !notice"
                  class="text-xs text-muted-foreground"
                >
                  {{ t("assistantChat.turnFailed") }}
                </p>
                <div
                  v-if="turn.artifacts.sources.length"
                  class="flex flex-wrap gap-1"
                  :aria-label="t('assistantChat.sources')"
                >
                  <RouterLink
                    v-for="source in turn.artifacts.sources"
                    :key="`${source.kind}:${source.id}`"
                    :to="assistantSourcePath(source)"
                    :title="source.label"
                    class="source-chip"
                  >
                    <Link :size="13" /><span>{{ source.label }}</span>
                  </RouterLink>
                </div>
                <AssistantQueryResult
                  v-for="(result, i) in turn.artifacts.results"
                  :key="i"
                  :result="result"
                />
                <div v-for="query in turn.artifacts.queries" :key="query.id">
                  <el-button
                    link
                    type="primary"
                    :loading="rerunning.has(query.id)"
                    @click="rerun(turn.id, query.id)"
                  >
                    {{ t("assistantChat.rerunQuery") }}
                  </el-button>
                  <AssistantQueryResult
                    v-for="(result, i) in rerunResults[query.id]"
                    :key="i"
                    :result="result"
                  />
                  <p
                    v-if="rerunResults[query.id]?.length === 0"
                    class="text-xs text-muted-foreground"
                  >
                    {{ t("assistantChat.emptyResult") }}
                  </p>
                </div>
                <Confirmation
                  v-for="proposal in turn.proposals"
                  :key="proposal.id"
                  :state="proposalState(proposal)"
                  :approval="proposalApproval(proposal)"
                  class="proposal-confirm"
                >
                  <ConfirmationTitle class="block">
                    <strong>{{ proposal.change.target_name }} · {{ proposal.change.field }}</strong>
                    <dl class="grid grid-cols-[auto_1fr] gap-x-2 text-xs mt-1">
                      <dt>{{ t("assistant.current") }}</dt>
                      <dd>{{ proposal.change.current_value || "—" }}</dd>
                      <dt>{{ t("assistant.suggested") }}</dt>
                      <dd>{{ proposal.change.proposed_value }}</dd>
                    </dl>
                    <p v-if="proposal.change.reason" class="text-xs text-muted-foreground mt-1">
                      {{ proposal.change.reason }}
                    </p>
                    <p
                      v-if="conflicts.has(proposal.id)"
                      class="text-xs text-[var(--ep-color-warning)] mt-1"
                      role="alert"
                    >
                      {{ t("assistantChat.conflict") }}
                    </p>
                  </ConfirmationTitle>
                  <ConfirmationRequest>
                    <ConfirmationActions>
                      <ConfirmationAction
                        variant="outline"
                        :disabled="proposalBusy.has(proposal.id)"
                        @click="decide(proposal, 'reject')"
                        >{{ t("assistantChat.reject") }}</ConfirmationAction
                      >
                      <ConfirmationAction
                        :disabled="proposalBusy.has(proposal.id) || conflicts.has(proposal.id)"
                        @click="decide(proposal, 'apply')"
                        >{{ t("assistantChat.confirm") }}</ConfirmationAction
                      >
                    </ConfirmationActions>
                  </ConfirmationRequest>
                  <ConfirmationAccepted>
                    <el-tag size="small" type="success">{{
                      t("assistantChat.status.APPLIED")
                    }}</el-tag>
                  </ConfirmationAccepted>
                  <ConfirmationRejected>
                    <el-tag size="small" type="info">{{
                      t("assistantChat.status.REJECTED")
                    }}</el-tag>
                  </ConfirmationRejected>
                </Confirmation>
              </template>

              <section
                v-for="(item, i) in dictItems.filter((it) => !it.ignored)"
                :key="`dict-${i}`"
                class="proposal-card"
              >
                <strong>{{ item.target_key }} · {{ item.field }}</strong>
                <dl class="grid grid-cols-[auto_1fr] gap-x-2 text-xs">
                  <dt>{{ t("assistant.current") }}</dt>
                  <dd>{{ item.current_value || "—" }}</dd>
                  <dt>{{ t("assistant.suggested") }}</dt>
                  <dd>{{ item.suggested_value }}</dd>
                </dl>
                <p v-if="item.evidence" class="text-xs text-muted-foreground">
                  {{ item.evidence }}
                </p>
                <div v-if="!item.applied">
                  <el-button
                    size="small"
                    type="primary"
                    :disabled="dictApplying"
                    @click="applyDictItem(item)"
                    >{{ t("assistant.apply") }}</el-button
                  >
                  <el-button size="small" @click="ignoreDictItem(item)">{{
                    t("assistantChat.reject")
                  }}</el-button>
                </div>
                <el-tag v-else size="small" type="success">{{ t("assistant.applied") }}</el-tag>
              </section>
              <Message v-if="inFlight" from="user"
                ><MessageContent>{{ inFlight }}</MessageContent></Message
              >
              <Message v-if="busy" from="assistant">
                <MessageContent>
                  <p v-if="activeTool" class="text-xs text-muted-foreground" role="status">
                    {{ t("assistantChat.callingTool", { tool: activeTool }) }}
                  </p>
                  <MessageResponse v-if="draft" :content="draft" />
                  <Loader v-else :size="16" :aria-label="t('assistantChat.thinking')" />
                </MessageContent>
              </Message>
              <p v-if="notice" class="text-xs text-muted-foreground" role="status">
                {{ t(`assistantChat.${notice}`) }}
              </p>
              <el-button
                v-if="turns.length && !busy"
                link
                type="primary"
                class="self-start"
                :disabled="loading || turns[turns.length - 1]?.status === 'RUNNING'"
                @click="send(true)"
              >
                <RotateCcw :size="14" class="mr-1" />{{ t("assistantChat.retry") }}
              </el-button>
            </ConversationContent>
            <ConversationScrollButton />
          </Conversation>

          <Suggestions v-if="!busy && !loading" class="px-3 py-1">
            <Suggestion
              v-for="prompt in prompts"
              :key="prompt"
              :suggestion="t(`assistantChat.${prompt}`)"
              @click="send(false, t(`assistantChat.${prompt}`))"
            />
          </Suggestions>
          <PromptInput
            :key="composerRevision"
            :initial-input="input"
            class="chat-input"
            @submit="({ text }) => send(false, text)"
          >
            <PromptInputBody>
              <PromptInputTextarea
                :disabled="busy || loading"
                maxlength="8000"
                :placeholder="t('assistantChat.placeholder')"
                :aria-label="t('assistantChat.message')"
              />
            </PromptInputBody>
            <PromptInputFooter>
              <el-button
                link
                :disabled="busy || loading"
                :aria-label="t('assistant.uploadDict')"
                @click="pickDictFile"
              >
                <Paperclip :size="15" />
              </el-button>
              <input
                ref="filePicker"
                type="file"
                accept=".xlsx"
                class="hidden"
                @change="onDictFile"
              />
              <span class="flex-1" />
              <el-button v-if="busy" :aria-label="t('assistantChat.stop')" @click="stop"
                ><Square :size="16"
              /></el-button>
              <PromptInputSubmit
                v-else
                :disabled="loading"
                :aria-label="t('assistantChat.send')"
                status="ready"
              />
            </PromptInputFooter>
          </PromptInput>

          <el-dialog
            v-model="dictDialog"
            :title="t('assistant.dictionary')"
            width="380px"
            append-to-body
          >
            <p class="text-xs text-muted-foreground mb-2">{{ dictFileName }}</p>
            <el-select
              v-model="dictSubject"
              :placeholder="t('assistant.subjectSelect')"
              class="w-full mb-2"
            >
              <el-option
                v-for="subject in dictSubjects"
                :key="subject.id"
                :value="subject.id"
                :label="subject.name"
              />
            </el-select>
            <el-input
              v-model="dictInstructions"
              type="textarea"
              :rows="3"
              :aria-label="t('assistant.instructions')"
            />
            <template #footer>
              <el-button @click="dictDialog = false">{{ t("common.cancel") }}</el-button>
              <el-button
                type="primary"
                :loading="dictBusy"
                :disabled="!dictSubject"
                @click="generateDictDraft"
                >{{ t("assistant.generate") }}</el-button
              >
            </template>
          </el-dialog>
        </template>
      </div>
    </transition>

    <button
      class="fab"
      :aria-expanded="open"
      :aria-label="t('assistantChat.title')"
      @click="open = !open"
    >
      <MessageCircleMore :size="22" />
    </button>
  </div>
</template>

<style scoped>
.floating-assistant {
  position: fixed;
  right: 24px;
  bottom: 24px;
  z-index: 2000;
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 12px;
}

.fab {
  width: 52px;
  height: 52px;
  border-radius: 50%;
  border: none;
  cursor: pointer;
  display: flex;
  align-items: center;
  justify-content: center;
  color: #fff;
  background: var(--xiaoai-blue, #2563eb);
  box-shadow: 0 6px 16px rgba(0, 0, 0, 0.18);
  transition: transform 0.15s ease;
}

.fab:hover {
  transform: scale(1.06);
}

.chat-panel {
  width: 400px;
  max-width: calc(100vw - 48px);
  height: 600px;
  max-height: calc(100dvh - 140px);
  display: flex;
  flex-direction: column;
  overflow: hidden;
  background: var(--background);
  border: 1px solid var(--border);
  border-radius: 12px;
  box-shadow: 0 12px 32px rgba(0, 0, 0, 0.16);
}

.chat-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 10px 14px;
  border-bottom: 1px solid var(--border);
}

@media (width < 768px) {
  .floating-assistant {
    right: 12px;
    bottom: max(12px, env(safe-area-inset-bottom));
  }

  .fab {
    width: 44px;
    height: 44px;
  }

  .chat-panel {
    width: calc(100vw - 24px);
    max-width: none;
    max-height: calc(100dvh - 124px);
  }

  .chat-header :deep(.ep-button + .ep-button) {
    margin-inline-start: 0;
  }
}

.history-panel {
  flex: 1;
  overflow-y: auto;
  padding: 8px;
}

.history-row {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 8px 10px;
  border-radius: 8px;
  cursor: pointer;
}

.history-row:hover {
  background: var(--accent);
}

.chat-input {
  border-top: 1px solid var(--border);
}

.source-chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  border: 1px solid var(--border);
  border-radius: 12px;
  padding: 4px 8px;
  font-size: 12px;
}

.source-chip:hover {
  color: var(--ep-color-primary);
  border-color: var(--ep-color-primary);
}

.chat-input :deep(form) {
  border: none;
  box-shadow: none;
}

.proposal-card {
  border: 1px solid var(--border);
  border-radius: 8px;
  padding: 10px;
  margin-left: 4px;
  display: flex;
  flex-direction: column;
  gap: 6px;
  background: var(--muted);
}

.proposal-diff {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.diff-row {
  display: flex;
  gap: 8px;
  font-size: 12px;
}

.diff-label {
  flex-shrink: 0;
  width: 64px;
  color: var(--muted-foreground);
}

.diff-value {
  word-break: break-all;
  color: var(--foreground);
}

.fade-scale-enter-active,
.fade-scale-leave-active {
  transition:
    opacity 0.15s ease,
    transform 0.15s ease;
}

.fade-scale-enter-from,
.fade-scale-leave-to {
  opacity: 0;
  transform: translateY(8px) scale(0.98);
}
</style>
