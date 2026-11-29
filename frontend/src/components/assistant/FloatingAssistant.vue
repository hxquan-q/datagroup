<script setup lang="ts">
import { nextTick, ref } from "vue";
import { useI18n } from "vue-i18n";
import { Check, MessageCircleMore, Send, Sparkles, X } from "@lucide/vue";
import { assistantChat, applyAssistantProposal, type AssistantProposal, type ChatMessage } from "~/api/assistantChat";
import { notifyError } from "~/api/http";

interface DisplayMessage {
  role: "user" | "assistant";
  content: string;
  proposals?: AssistantProposal[];
}

const { t } = useI18n();

const open = ref(false);
const input = ref("");
const loading = ref(false);
const messages = ref<DisplayMessage[]>([]);
const applyStates = ref<Record<string, "applying" | "applied" | "already_applied">>({});
const listRef = ref<HTMLElement>();

function proposalKey(p: AssistantProposal) {
  return `${p.kind}:${p.target_id}:${p.field}`;
}

async function scrollToBottom() {
  await nextTick();
  listRef.value?.scrollTo({ top: listRef.value.scrollHeight });
}

async function send() {
  const text = input.value.trim();
  if (!text || loading.value) return;
  input.value = "";
  messages.value.push({ role: "user", content: text });
  await scrollToBottom();
  loading.value = true;
  try {
    const history: ChatMessage[] = messages.value.map((m) => ({ role: m.role, content: m.content }));
    const reply = await assistantChat(history);
    if (!reply.llm_configured) {
      messages.value.push({ role: "assistant", content: t("assistantChat.notConfigured") });
    } else {
      messages.value.push({
        role: "assistant",
        content: reply.reply || "",
        proposals: reply.proposals?.length ? reply.proposals : undefined,
      });
    }
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    loading.value = false;
    await scrollToBottom();
  }
}

async function confirmProposal(proposal: AssistantProposal) {
  const key = proposalKey(proposal);
  applyStates.value[key] = "applying";
  try {
    const result = await applyAssistantProposal(proposal);
    applyStates.value[key] = result.result === "applied" ? "applied" : "already_applied";
  } catch (error) {
    delete applyStates.value[key];
    notifyError(error, t("common.operationFailed"));
  }
}

function dismissProposal(proposal: AssistantProposal) {
  applyStates.value[proposalKey(proposal)] = "already_applied";
}

function quickAsk(text: string) {
  input.value = text;
  send();
}
</script>

<template>
  <div class="floating-assistant">
    <transition name="fade-scale">
      <div v-if="open" class="chat-panel panel" role="dialog" :aria-label="t('assistantChat.title')">
        <div class="chat-header">
          <div class="flex items-center gap-2">
            <Sparkles :size="16" class="text-[var(--ep-color-primary)]" />
            <span class="font-semibold text-[15px]">{{ t("assistantChat.title") }}</span>
          </div>
          <el-button link :aria-label="t('assistantChat.close')" @click="open = false">
            <X :size="16" />
          </el-button>
        </div>

        <div ref="listRef" class="chat-messages">
          <div v-if="!messages.length" class="chat-empty">
            <p class="text-[13px] text-[var(--ep-text-color-secondary)]">{{ t("assistantChat.empty") }}</p>
            <div class="flex flex-col gap-2 mt-3">
              <el-button
                v-for="q in [t('assistantChat.suggestion1'), t('assistantChat.suggestion2'), t('assistantChat.suggestion3')]"
                :key="q"
                size="small"
                class="!ml-0 text-left"
                @click="quickAsk(q)"
              >{{ q }}</el-button>
            </div>
          </div>

          <template v-for="(msg, i) in messages" :key="i">
            <div class="chat-row" :class="msg.role">
              <div class="chat-bubble" :class="msg.role">{{ msg.content }}</div>
            </div>
            <template v-if="msg.proposals">
              <div v-for="p in msg.proposals" :key="proposalKey(p)" class="proposal-card">
                <div class="text-xs font-semibold text-[var(--ep-text-color-primary)]">
                  {{ p.kind === "metric" ? t("assistantChat.metric") : t("assistantChat.term") }} · {{ p.target_name }} · {{ p.field }}
                </div>
                <div class="proposal-diff">
                  <div class="diff-row">
                    <span class="diff-label">{{ t("assistant.current") }}</span>
                    <span class="diff-value">{{ p.current_value || "—" }}</span>
                  </div>
                  <div class="diff-row">
                    <span class="diff-label">{{ t("assistant.suggested") }}</span>
                    <span class="diff-value text-[var(--ep-color-primary)]">{{ p.proposed_value }}</span>
                  </div>
                </div>
                <div v-if="p.reason" class="text-[11px] text-[var(--ep-text-color-secondary)]">{{ p.reason }}</div>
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
                  <el-tag v-else-if="applyStates[proposalKey(p)] === 'already_applied'" type="info" size="small">
                    {{ t("assistantChat.done") }}
                  </el-tag>
                  <el-tag v-else type="warning" size="small">{{ t("assistantChat.applying") }}</el-tag>
                </div>
              </div>
            </template>
          </template>

          <div v-if="loading" class="chat-row assistant">
            <div class="chat-bubble assistant typing">…</div>
          </div>
        </div>

        <div class="chat-input">
          <el-input
            v-model="input"
            :placeholder="t('assistantChat.placeholder')"
            @keydown.enter.exact.prevent="send"
          />
          <el-button type="primary" :loading="loading" :aria-label="t('assistantChat.send')" @click="send">
            <Send :size="15" />
          </el-button>
        </div>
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
  background: var(--ep-color-primary);
  box-shadow: 0 6px 16px rgba(0, 0, 0, 0.18);
  transition: transform 0.15s ease;
}

.fab:hover {
  transform: scale(1.06);
}

.chat-panel {
  width: 380px;
  max-width: calc(100vw - 48px);
  height: 560px;
  max-height: calc(100vh - 140px);
  display: flex;
  flex-direction: column;
  overflow: hidden;
  background: var(--ep-bg-color);
  border: 1px solid var(--ep-border-color-light);
  border-radius: 12px;
  box-shadow: 0 12px 32px rgba(0, 0, 0, 0.16);
}

.chat-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 12px 16px;
  border-bottom: 1px solid var(--ep-border-color-lighter);
}

.chat-messages {
  flex: 1;
  overflow-y: auto;
  padding: 12px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.chat-empty {
  padding: 16px 8px;
}

.chat-row {
  display: flex;
}

.chat-row.user {
  justify-content: flex-end;
}

.chat-bubble {
  max-width: 82%;
  padding: 8px 12px;
  border-radius: 12px;
  font-size: 13px;
  line-height: 1.55;
  white-space: pre-wrap;
  word-break: break-word;
  background: var(--ep-fill-color-light);
  color: var(--ep-text-color-primary);
}

.chat-bubble.user {
  background: var(--ep-color-primary);
  color: #fff;
}

.chat-bubble.typing {
  color: var(--ep-text-color-secondary);
  letter-spacing: 2px;
}

.proposal-card {
  border: 1px solid var(--ep-border-color-light);
  border-radius: 8px;
  padding: 10px;
  margin-left: 4px;
  display: flex;
  flex-direction: column;
  gap: 6px;
  background: var(--ep-fill-color-lighter);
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
  color: var(--ep-text-color-secondary);
}

.diff-value {
  word-break: break-all;
  color: var(--ep-text-color-primary);
}

.chat-input {
  display: flex;
  gap: 8px;
  padding: 12px;
  border-top: 1px solid var(--ep-border-color-lighter);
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
