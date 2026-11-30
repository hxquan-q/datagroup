<script setup lang="ts">
import { ref } from "vue";
import { useLocalStorage } from "@vueuse/core";
import { useI18n } from "vue-i18n";
import { Check, Copy, FlaskConical, RotateCcw } from "@lucide/vue";
import { notifyError } from "~/api/http";
import { listModels, type ModelVO } from "~/api/assistantChat";
import {
  streamPlaygroundChat,
  type PlaygroundHistoryMessage,
  type PlaygroundToolCallTrace,
} from "~/api/mcp-playground";
import { Conversation, ConversationContent, ConversationEmptyState, ConversationScrollButton } from "~/components/ai-elements/conversation";
import { Message, MessageContent, MessageResponse } from "~/components/ai-elements/message";
import { Loader } from "~/components/ai-elements/loader";
import { PromptInput, PromptInputBody, PromptInputFooter, PromptInputSubmit, PromptInputTextarea } from "~/components/ai-elements/prompt-input";
import { Suggestion, Suggestions } from "~/components/ai-elements/suggestion";
import { Tool, ToolContent, ToolHeader, ToolInput, ToolOutput } from "~/components/ai-elements/tool";

const props = defineProps<{ serviceId: string }>();
const { t } = useI18n();

interface ChatTurn {
  id: number
  role: "user" | "assistant";
  content: string;
  toolCalls?: PlaygroundToolCallTrace[];
  stats?: { tools: number; seconds: number };
}

const turns = ref<ChatTurn[]>([]);
const models = ref<ModelVO[]>([]);
const selectedModelId = useLocalStorage("xiaoai.playground.defaultModelId", "");
const thinkingStrength = useLocalStorage("xiaoai.playground.thinkingStrength", "medium");
(async () => {
  try {
    models.value = ((await listModels()) as unknown as ModelVO[]).filter(m => m.enabled !== false);
    if (!selectedModelId.value) {
      const def = models.value.find(m => m.is_default);
      if (def) selectedModelId.value = def.id;
    }
  } catch { /* model list unavailable (non-admin) — fall back to server default */ }
})();
const input = ref("");
const sending = ref(false);
const composerRevision = ref(0);
let nextTurnId = 1;
let activeAbort: AbortController | null = null;

function toolState(call: PlaygroundToolCallTrace) {
  return call.success ? "output-available" as const : "output-error" as const;
}

function toolType(name: string): `tool-${string}` {
  return `tool-${name}`;
}

async function handleSend(text?: string) {
  const message = (text ?? input.value).trim();
  if (!message || sending.value) return;
  input.value = "";
  composerRevision.value++;
  sending.value = true;
  const startedAt = Date.now();
  activeAbort = new AbortController();

  // Backend accepts at most 40 history entries; cap to the most recent exchanges.
  const history: PlaygroundHistoryMessage[] = turns.value.slice(-20).map((turn) => ({
    role: turn.role,
    content: turn.content,
  }));
  turns.value.push({ id: nextTurnId++, role: "user", content: message });

  const turnCountBefore = turns.value.length - 1;
  turns.value.push({ id: nextTurnId++, role: "assistant", content: "", toolCalls: [] });
  const assistantIdx = turns.value.length - 1;
  const assistantTurn = () => turns.value[assistantIdx] as ChatTurn | undefined;
  try {
    let failed: string | null = null;
    await streamPlaygroundChat(props.serviceId, message, history, {
      onDelta: (piece) => {
        if (!assistantTurn()) return;
        assistantTurn()!.content += piece;
      },
      onTrace: (trace) => {
        if (!assistantTurn()) return;
        assistantTurn()!.toolCalls!.push({
          name: trace.name,
          arguments: trace.arguments ?? {},
          success: trace.success,
          result_preview: trace.preview,
        });
      },
      onDone: (resp) => {
        if (!assistantTurn()) return;
        assistantTurn()!.content = resp.reply || t("playground.emptyReply");
        assistantTurn()!.toolCalls = (resp.tool_calls ?? []).length > 0 ? resp.tool_calls : assistantTurn()!.toolCalls;
        const count = assistantTurn()!.toolCalls?.length ?? 0;
        assistantTurn()!.stats = { tools: count, seconds: Math.round((Date.now() - startedAt) / 100) / 10 };
      },
      onError: (message) => {
        failed = message;
      },
    }, activeAbort.signal, selectedModelId.value || undefined, thinkingStrength.value || undefined);
    if (failed) {
      throw new Error(failed);
    }
    if (assistantTurn() && !assistantTurn()!.content && (assistantTurn()!.toolCalls ?? []).length === 0) {
      assistantTurn()!.content = t("playground.emptyReply");
    }
  } catch (error) {
    const aborted = error instanceof DOMException && error.name === "AbortError";
    if (!aborted) {
      if (turns.value.length > turnCountBefore) {
        turns.value = turns.value.slice(0, turnCountBefore);
        input.value = message;
        composerRevision.value++;
      }
      notifyError(error, t("playground.sendFailed"));
    } else if (assistantTurn() && !assistantTurn()!.content) {
      assistantTurn()!.content = t("playground.stopped");
    }
  } finally {
    sending.value = false;
    activeAbort = null;
  }
}

function handleStop() {
  activeAbort?.abort();
}

function handleReset() {
  turns.value = [];
}

const copiedTurnId = ref(0);
async function handleCopy(turn: ChatTurn) {
  try {
    await navigator.clipboard.writeText(turn.content);
    copiedTurnId.value = turn.id;
    window.setTimeout(() => { if (copiedTurnId.value === turn.id) copiedTurnId.value = 0; }, 1500);
  } catch { /* clipboard unavailable */ }
}

function handleRetry(turnIdx: number) {
  if (sending.value) return;
  // Resend the closest preceding user message, dropping everything after it.
  for (let i = turnIdx - 1; i >= 0; i--) {
    if (turns.value[i].role === "user") {
      const text = turns.value[i].content;
      turns.value = turns.value.slice(0, i);
      handleSend(text);
      return;
    }
  }
}
</script>

<template>
  <div class="flex flex-col h-full min-h-[420px] max-w-3xl mx-auto w-full">
    <div class="flex items-center justify-end pb-2 flex-shrink-0">
      <el-button link type="primary" :disabled="turns.length === 0" @click="handleReset">
        <RotateCcw :size="13" class="mr-1" />{{ t("playground.reset") }}
      </el-button>
    </div>

    <Conversation class="flex-1 min-h-0">
      <ConversationContent>
        <ConversationEmptyState v-if="!turns.length && !sending">
          <div class="flex flex-col items-center gap-2 px-6 py-12 text-center">
            <div class="w-11 h-11 rounded-xl bg-[var(--ep-color-primary-light-9)] flex items-center justify-center">
              <FlaskConical :size="20" class="text-[var(--ep-color-primary)]" />
            </div>
            <p class="text-sm font-semibold">{{ t("playground.emptyTitle") }}</p>
            <p class="text-[13px] text-muted-foreground leading-relaxed max-w-[340px]">{{ t("playground.empty") }}</p>
          </div>
        </ConversationEmptyState>

        <template v-for="(turn, turnIdx) in turns" :key="turn.id">
          <Message :from="turn.role">
            <MessageContent>
              <template v-if="turn.role === 'assistant'">
                <Tool v-for="(call, callIdx) in turn.toolCalls ?? []" :key="callIdx" class="mb-0.5 border-0 rounded-none border-b border-border/40 last:border-b-0">
                  <ToolHeader
                    :type="toolType(call.name)"
                    :state="toolState(call)"
                  />
                  <ToolContent>
                    <ToolInput :input="call.arguments" />
                    <ToolOutput :output="call.success ? call.result_preview : undefined" :error-text="call.success ? undefined : call.result_preview" />
                  </ToolContent>
                </Tool>
                <MessageResponse v-if="turn.content" :content="turn.content" />
                <div v-if="turn.content && turn.stats" class="mt-2 flex items-center gap-1 text-muted-foreground">
                  <button type="button" class="p-1 rounded hover:text-foreground cursor-pointer" :aria-label="t('playground.copy')" @click="handleCopy(turn)">
                    <Check v-if="copiedTurnId === turn.id" :size="13" />
                    <Copy v-else :size="13" />
                  </button>
                  <button type="button" class="p-1 rounded hover:text-foreground cursor-pointer" :aria-label="t('playground.retry')" @click="handleRetry(turnIdx)">
                    <RotateCcw :size="13" />
                  </button>
                  <span class="ml-2 text-[11px] tabular-nums">
                    {{ t("playground.statsLine", { tools: turn.stats.tools, seconds: turn.stats.seconds }) }}
                  </span>
                </div>
              </template>
              <template v-else>{{ turn.content }}</template>
            </MessageContent>
          </Message>
        </template>

        <Message v-if="sending" from="assistant">
          <MessageContent>
            <Loader :size="16" :aria-label="t('playground.thinking')" />
          </MessageContent>
        </Message>
      </ConversationContent>
      <ConversationScrollButton />
    </Conversation>

    <Suggestions v-if="!sending && !turns.length" class="px-1 py-1">
      <Suggestion
        v-for="key in ['suggestion1', 'suggestion2', 'suggestion3']"
        :key="key"
        :suggestion="t(`playground.${key}`)"
        @click="handleSend(t(`playground.${key}`))"
      />
    </Suggestions>

    <PromptInput :key="composerRevision" :initial-input="input" class="mt-2" @submit="({ text }) => handleSend(text)">
      <PromptInputBody>
        <PromptInputTextarea
          :disabled="sending"
          maxlength="4000"
          :placeholder="t('playground.placeholder')"
        />
      </PromptInputBody>
      <PromptInputFooter>
        <div v-if="models.length" class="flex items-center">
          <select
            v-model="selectedModelId"
            class="h-7 rounded-md border border-[var(--ep-border-color)] bg-transparent px-1.5 text-xs text-[var(--ep-text-color-secondary)] cursor-pointer"
            :aria-label="t('playground.modelPicker')"
          >
            <option value="">{{ t("playground.defaultModel") }}</option>
            <option v-for="m in models" :key="m.id" :value="m.id">{{ m.model_name }}</option>
          </select>
        </div>
        <div class="flex-1" />
        <button
          v-if="sending"
          type="button"
          class="inline-flex items-center gap-1 rounded-md border border-[var(--ep-border-color)] px-2.5 py-1 text-xs text-[var(--ep-text-color-secondary)] hover:text-[var(--ep-color-primary)] hover:border-[var(--ep-color-primary-light-5)] cursor-pointer"
          :aria-label="t('playground.stop')"
          @click="handleStop"
        >
          {{ t("playground.stop") }}
        </button>
        <PromptInputSubmit v-else :status="'ready'" />
      </PromptInputFooter>
    </PromptInput>
  </div>
</template>
