<script setup lang="ts">
import { computed, nextTick, onMounted, reactive, ref } from "vue";
import { useI18n } from "vue-i18n";
import { useRouter } from "vue-router";
import { Check, History, MessageCircleMore, Plus, Settings, Trash2, X } from "@lucide/vue";
import { streamAssistantChat, assistantAccess,
  applyAssistantProposal,
  deleteAssistantSession,
  getSessionMessages,
  listAssistantSessions,
  type AssistantProposal,
  type SessionVO,
} from "~/api/assistantChat";
import { notifyError } from "~/api/http";
import { Conversation, ConversationContent, ConversationEmptyState, ConversationScrollButton } from "~/components/ai-elements/conversation";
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

interface DisplayMessage {
  role: "user" | "assistant";
  content: string;
  proposals?: AssistantProposal[];
}

const { t } = useI18n();
const router = useRouter();

const open = ref(false);
const loading = ref(false);
const toolStatus = ref<string | null>(null);
const messages = ref<DisplayMessage[]>([]);
const sessionId = ref<string | null>(null);
const sessions = ref<SessionVO[]>([]);
const showHistory = ref(false);
const applyStates = ref<Record<string, "applying" | "applied" | "already_applied" | "conflict">>({});

const isAdmin = ref(false);

const suggestions = computed(() => [
  t("assistantChat.suggestion1"),
  t("assistantChat.suggestion2"),
  t("assistantChat.suggestion3"),
]);

function proposalKey(p: AssistantProposal) {
  return `${p.kind}:${p.target_id}:${p.field}:${p.proposed_value}`;
}

async function loadSessions() {
  try {
    sessions.value = await listAssistantSessions();
  } catch {
    // session listing is best-effort
  }
}

onMounted(loadSessions);

async function openSession(id: string) {
  try {
    const rows = await getSessionMessages(id);
    sessionId.value = id;
    messages.value = rows.map((r) => ({
      role: r.role,
      content: r.content ?? "",
      proposals: r.proposals?.length ? (r.proposals as AssistantProposal[]) : undefined,
    }));
    showHistory.value = false;
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  }
}

function newSession() {
  sessionId.value = null;
  messages.value = [];
  showHistory.value = false;
}

async function removeSession(id: string, event: Event) {
  event.stopPropagation();
  try {
    await deleteAssistantSession(id);
    sessions.value = sessions.value.filter((s) => s.id !== id);
    if (sessionId.value === id) {
      newSession();
    }
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  }
}

async function onSubmit({ text }: { text: string }) {
  const value = text.trim();
  if (!value || loading.value) return;
  messages.value.push({ role: "user", content: value });
  showHistory.value = false;
  loading.value = true;
  await nextTick();
  try {
    const streamingMsg = reactive({ role: "assistant" as const, content: "", proposals: undefined as AssistantProposal[] | undefined });
    let added = false;
    toolStatus.value = null;
    await streamAssistantChat(sessionId.value, value, {
      onStatus: (tool) => {
        toolStatus.value = tool;
      },
      onDelta: (token) => {
        toolStatus.value = null;
        if (!added) {
          messages.value.push(streamingMsg);
          added = true;
        }
        streamingMsg.content += token;
      },
      onDone: (outcome) => {
        if (!outcome.llm_configured) {
          if (added) messages.value.splice(messages.value.indexOf(streamingMsg), 1);
          messages.value.push({ role: "assistant", content: t("assistantChat.notConfigured") });
          return;
        }
        sessionId.value = outcome.session_id;
        if (!added) {
          messages.value.push(streamingMsg);
          added = true;
        }
        streamingMsg.content = outcome.reply || streamingMsg.content;
        streamingMsg.proposals = outcome.proposals?.length ? outcome.proposals : undefined;
        loadSessions();
      },
      onError: (message) => {
        notifyError(new Error(message), t("common.operationFailed"));
      },
    });
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    loading.value = false;
    toolStatus.value = null;
  }
}

async function confirmProposal(proposal: AssistantProposal) {
  const key = proposalKey(proposal);
  applyStates.value[key] = "applying";
  try {
    const result = await applyAssistantProposal(proposal);
    applyStates.value[key] = result.result === "applied" ? "applied" : result.result === "conflict" ? "conflict" : "already_applied";
  } catch (error) {
    delete applyStates.value[key];
    notifyError(error, t("common.operationFailed"));
  }
}

function dismissProposal(proposal: AssistantProposal) {
  applyStates.value[proposalKey(proposal)] = "already_applied";
}

function quickAsk(text: string) {
  onSubmit({ text });
}

function openSettings() {
  open.value = false;
  router.push("/assistant-settings");
}
assistantAccess().then((r) => (isAdmin.value = r.admin)).catch(() => {});
</script>

<template>
  <div class="floating-assistant">
    <transition name="fade-scale">
      <div v-if="open" class="chat-panel" role="dialog" :aria-label="t('assistantChat.title')">
        <div class="chat-header">
          <div class="flex items-center gap-2 text-foreground">
            <span class="font-semibold text-[15px]">{{ t("assistantChat.title") }}</span>
          </div>
          <div class="flex items-center gap-1">
            <el-button link :aria-label="t('assistantChat.newChat')" @click="newSession">
              <Plus :size="16" />
            </el-button>
            <el-button link :aria-label="t('assistantChat.history')" @click="showHistory = !showHistory; loadSessions()">
              <History :size="16" />
            </el-button>
            <el-button v-if="isAdmin" link :aria-label="t('assistantChat.settings')" @click="openSettings">
              <Settings :size="16" />
            </el-button>
            <el-button link :aria-label="t('assistantChat.close')" @click="open = false">
              <X :size="16" />
            </el-button>
          </div>
        </div>

        <div v-if="showHistory" class="history-panel">
          <div v-if="!sessions.length" class="p-4 text-[13px] text-muted-foreground">{{ t("assistantChat.noSessions") }}</div>
          <div
            v-for="s in sessions"
            :key="s.id"
            class="history-row"
            @click="openSession(s.id)"
          >
            <span class="flex-1 truncate text-[13px] text-foreground">{{ s.title || t("assistantChat.untitled") }}</span>
            <el-button link size="small" :aria-label="t('common.delete')" @click="removeSession(s.id, $event)">
              <Trash2 :size="13" />
            </el-button>
          </div>
        </div>

        <template v-else>
          <Conversation class="flex-1 min-h-0">
            <ConversationContent>
              <ConversationEmptyState v-if="!messages.length">
                <div class="flex flex-col items-start gap-3 text-left">
                  <p class="text-[13px] text-muted-foreground">{{ t("assistantChat.empty") }}</p>
                  <Suggestions class="!flex-wrap whitespace-normal">
                    <Suggestion
                      v-for="q in suggestions"
                      :key="q"
                      :suggestion="q"
                      @click="quickAsk"
                    />
                  </Suggestions>
                </div>
              </ConversationEmptyState>

              <template v-for="(msg, i) in messages" :key="i">
                <Message :from="msg.role">
                  <MessageContent>
                    <MessageResponse v-if="msg.role === 'assistant'" :content="msg.content" />
                    <template v-else>{{ msg.content }}</template>
                  </MessageContent>
                </Message>
                <template v-if="msg.proposals">
                  <div v-for="p in msg.proposals" :key="proposalKey(p)" class="proposal-card">
                    <div class="text-xs font-semibold text-foreground">
                      {{ p.kind === "metric" ? t("assistantChat.metric") : t("assistantChat.term") }} · {{ p.target_name }} · {{ p.field }}
                    </div>
                    <div class="proposal-diff">
                      <div class="diff-row">
                        <span class="diff-label">{{ t("assistant.current") }}</span>
                        <span class="diff-value">{{ p.current_value || "—" }}</span>
                      </div>
                      <div class="diff-row">
                        <span class="diff-label">{{ t("assistant.suggested") }}</span>
                        <span class="diff-value text-primary">{{ p.proposed_value }}</span>
                      </div>
                    </div>
                    <div v-if="p.reason" class="text-[11px] text-muted-foreground">{{ p.reason }}</div>
                    <div class="flex gap-2 mt-1">
                      <template v-if="!applyStates[proposalKey(p)]">
                        <el-button type="primary" size="small" @click="confirmProposal(p)">
                          <Check :size="13" class="mr-1" />{{ t("assistantChat.confirm") }}
                        </el-button>
                        <el-button size="small" @click="dismissProposal(p)">{{ t("assistantChat.dismiss") }}</el-button>
                      </template>
                      <el-tag v-else-if="applyStates[proposalKey(p)] === 'applied'" type="success" size="small">
                        {{ t("assistantChat.applied") }}
                      </el-tag>
                      <el-tag v-if="applyStates[proposalKey(p)] === 'conflict'" type="warning" size="small">
                        {{ t("assistantChat.conflict") }}
                      </el-tag>
                      <el-tag v-else-if="applyStates[proposalKey(p)] === 'already_applied'" type="info" size="small">
                        {{ t("assistantChat.done") }}
                      </el-tag>
                      <el-tag v-else type="warning" size="small">{{ t("assistantChat.applying") }}</el-tag>
                    </div>
                  </div>
                </template>
              </template>

              <Message v-if="loading" from="assistant">
                <MessageContent>
                  <div class="flex items-center gap-2">
                    <Loader :size="16" />
                    <span v-if="toolStatus" class="text-xs text-muted-foreground">
                      {{ t("assistantChat.callingTool", { tool: toolStatus }) }}
                    </span>
                  </div>
                </MessageContent>
              </Message>
            </ConversationContent>
            <ConversationScrollButton />
          </Conversation>

          <PromptInput class="chat-input" @submit="onSubmit">
            <PromptInputBody>
              <PromptInputTextarea :placeholder="t('assistantChat.placeholder')" />
            </PromptInputBody>
            <PromptInputFooter>
              <span />
              <PromptInputSubmit :status="loading ? 'submitted' : 'ready'" />
            </PromptInputFooter>
          </PromptInput>
        </template>
      </div>
    </transition>

    <button
      class="fab"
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
  max-height: calc(100vh - 140px);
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
  padding: 10px 14px;
  border-bottom: 1px solid var(--border);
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
  transition: opacity 0.15s ease, transform 0.15s ease;
}

.fade-scale-enter-from,
.fade-scale-leave-to {
  opacity: 0;
  transform: translateY(8px) scale(0.98);
}
</style>
