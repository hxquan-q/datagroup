<script setup lang="ts">
import { computed, ref } from "vue";
import { useLocalStorage } from "@vueuse/core";
import { useI18n } from "vue-i18n";
import { Check, ChevronDown, Copy, FlaskConical, History, RotateCcw, Trash2 } from "@lucide/vue";
import { notifyError } from "~/api/http";
import { listModels, type ModelVO } from "~/api/assistantChat";
import {
  deletePlaygroundSession,
  getPlaygroundSession,
  listPlaygroundSessions,
  savePlaygroundSession,
  streamPlaygroundChat,
  type PlaygroundHistoryMessage,
  type PlaygroundSessionVO,
  type PlaygroundToolCallTrace,
} from "~/api/mcp-playground";
import {
  Conversation,
  ConversationContent,
  ConversationEmptyState,
  ConversationScrollButton,
} from "~/components/ai-elements/conversation";
import { Message, MessageContent, MessageResponse } from "~/components/ai-elements/message";
import { Loader } from "~/components/ai-elements/loader";
import {
  ModelSelector,
  ModelSelectorContent,
  ModelSelectorEmpty,
  ModelSelectorGroup,
  ModelSelectorInput,
  ModelSelectorItem,
  ModelSelectorList,
  ModelSelectorTrigger,
} from "~/components/ai-elements/model-selector";
import {
  PromptInput,
  PromptInputBody,
  PromptInputFooter,
  PromptInputSubmit,
  PromptInputTextarea,
} from "~/components/ai-elements/prompt-input";
import { Suggestion, Suggestions } from "~/components/ai-elements/suggestion";
import {
  ChainOfThought,
  ChainOfThoughtContent,
  ChainOfThoughtHeader,
  ChainOfThoughtStep,
} from "~/components/ai-elements/chain-of-thought";
import { Reasoning, ReasoningContent, ReasoningTrigger } from "~/components/ai-elements/reasoning";
import { ToolInput, ToolOutput } from "~/components/ai-elements/tool";

const props = defineProps<{ serviceId: string }>();
const { t } = useI18n();

interface ChatTurn {
  id: number;
  role: "user" | "assistant";
  content: string;
  reasoning?: string;
  toolCalls?: PlaygroundToolCallTrace[];
  stats?: { tools: number; seconds: number };
}

const turns = ref<ChatTurn[]>([]);
const models = ref<ModelVO[]>([]);
const sessions = ref<PlaygroundSessionVO[]>([]);
const activeSessionId = ref("");
const historyOpen = ref(false);

async function refreshSessions() {
  try {
    sessions.value = (await listPlaygroundSessions(
      props.serviceId,
    )) as unknown as PlaygroundSessionVO[];
  } catch {
    /* history unavailable */
  }
}
refreshSessions();

interface StoredTurn {
  role: "user" | "assistant";
  content: string;
  reasoning?: string;
  toolCalls?: PlaygroundToolCallTrace[];
  stats?: { tools: number; seconds: number };
}

async function persistSession() {
  try {
    const transcript: StoredTurn[] = turns.value.map((turn) => ({
      role: turn.role,
      content: turn.content,
      reasoning: turn.reasoning,
      toolCalls: turn.toolCalls,
      stats: turn.stats,
    }));
    const firstUser = turns.value.find((turn) => turn.role === "user");
    const title = (firstUser?.content ?? "chat").slice(0, 60);
    const resp = await savePlaygroundSession(
      props.serviceId,
      title,
      JSON.stringify(transcript),
      activeSessionId.value || undefined,
    );
    activeSessionId.value = (resp as unknown as { id: string }).id;
    refreshSessions();
  } catch {
    /* persistence is best-effort */
  }
}

async function handleRestore(sessionId: string) {
  if (sending.value) return;
  try {
    const detail = (await getPlaygroundSession(
      props.serviceId,
      sessionId,
    )) as unknown as PlaygroundSessionVO;
    const stored = JSON.parse(detail.transcript ?? "[]") as StoredTurn[];
    turns.value = stored.map((turn) => ({ ...turn, id: nextTurnId++ }));
    activeSessionId.value = sessionId;
    historyOpen.value = false;
  } catch (error) {
    notifyError(error, t("playground.sendFailed"));
  }
}

async function handleDeleteSession(sessionId: string, event: Event) {
  event.stopPropagation();
  try {
    await deletePlaygroundSession(props.serviceId, sessionId);
    if (activeSessionId.value === sessionId) activeSessionId.value = "";
    refreshSessions();
  } catch {
    /* best-effort */
  }
}
const selectedModelId = useLocalStorage("xiaoai.playground.defaultModelId", "");
const thinkingStrength = useLocalStorage("xiaoai.playground.thinkingStrength", "medium");
(async () => {
  try {
    models.value = ((await listModels()) as unknown as ModelVO[]).filter(
      (m) => m.enabled !== false,
    );
    if (!selectedModelId.value) {
      const def = models.value.find((m) => m.is_default);
      if (def) selectedModelId.value = def.id;
    }
  } catch {
    /* model list unavailable (non-admin) — fall back to server default */
  }
})();
const modelPickerOpen = ref(false);
const currentModelName = computed(() => {
  const hit = models.value.find((m) => m.id === selectedModelId.value);
  return hit ? hit.model_name : t("playground.defaultModel");
});
function pickModel(id: string) {
  selectedModelId.value = id;
  modelPickerOpen.value = false;
}
const input = ref("");
const sending = ref(false);
const composerRevision = ref(0);
let nextTurnId = 1;
let activeAbort: AbortController | null = null;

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
    await streamPlaygroundChat(
      props.serviceId,
      message,
      history,
      {
        onDelta: (piece) => {
          if (!assistantTurn()) return;
          assistantTurn()!.content += piece;
        },
        onReasoning: (piece) => {
          if (!assistantTurn()) return;
          assistantTurn()!.reasoning = (assistantTurn()!.reasoning ?? "") + piece;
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
          assistantTurn()!.toolCalls =
            (resp.tool_calls ?? []).length > 0 ? resp.tool_calls : assistantTurn()!.toolCalls;
          const count = assistantTurn()!.toolCalls?.length ?? 0;
          assistantTurn()!.stats = {
            tools: count,
            seconds: Math.round((Date.now() - startedAt) / 100) / 10,
          };
          persistSession();
        },
        onError: (message) => {
          failed = message;
        },
      },
      activeAbort.signal,
      selectedModelId.value || undefined,
      thinkingStrength.value || undefined,
    );
    if (failed) {
      throw new Error(failed);
    }
    if (
      assistantTurn() &&
      !assistantTurn()!.content &&
      (assistantTurn()!.toolCalls ?? []).length === 0
    ) {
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
  activeSessionId.value = "";
}

const copiedTurnId = ref(0);
async function handleCopy(turn: ChatTurn) {
  try {
    await navigator.clipboard.writeText(turn.content);
    copiedTurnId.value = turn.id;
    window.setTimeout(() => {
      if (copiedTurnId.value === turn.id) copiedTurnId.value = 0;
    }, 1500);
  } catch {
    /* clipboard unavailable */
  }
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
  <div class="mx-auto flex h-full min-h-[360px] w-full min-w-0 max-w-3xl flex-col md:min-h-[420px]">
    <div class="flex shrink-0 flex-wrap items-center justify-end gap-1 pb-2">
      <el-popover v-model:visible="historyOpen" placement="bottom-end" :width="300" trigger="click">
        <template #reference>
          <el-button link type="primary" :aria-label="t('playground.history')">
            <History :size="13" class="mr-1" />{{ t("playground.history") }}
          </el-button>
        </template>
        <div class="max-h-72 overflow-auto">
          <p
            v-if="!sessions.length"
            class="text-xs text-[var(--ep-text-color-secondary)] px-1 py-2"
          >
            {{ t("playground.noHistory") }}
          </p>
          <div
            v-for="session in sessions"
            :key="session.id"
            class="flex items-center gap-1 rounded-md px-2 py-1.5 cursor-pointer hover:bg-[var(--ep-fill-color-light)]"
            @click="handleRestore(session.id)"
          >
            <span class="flex-1 min-w-0 truncate text-[13px]">{{ session.title }}</span>
            <button
              type="button"
              class="p-0.5 text-[var(--ep-text-color-secondary)] hover:text-[var(--ep-color-danger)] cursor-pointer"
              :aria-label="t('playground.deleteSession')"
              @click="handleDeleteSession(session.id, $event)"
            >
              <Trash2 :size="12" />
            </button>
          </div>
        </div>
      </el-popover>
      <el-button link type="primary" :disabled="turns.length === 0" @click="handleReset">
        <RotateCcw :size="13" class="mr-1" />{{ t("playground.reset") }}
      </el-button>
    </div>

    <Conversation class="flex-1 min-h-0">
      <ConversationContent>
        <ConversationEmptyState v-if="!turns.length && !sending">
          <div class="flex flex-col items-center gap-2 px-6 py-12 text-center">
            <div
              class="w-11 h-11 rounded-xl bg-[var(--ep-color-primary-light-9)] flex items-center justify-center"
            >
              <FlaskConical :size="20" class="text-[var(--ep-color-primary)]" />
            </div>
            <p class="text-sm font-semibold">{{ t("playground.emptyTitle") }}</p>
            <p class="text-[13px] text-muted-foreground leading-relaxed max-w-[340px]">
              {{ t("playground.empty") }}
            </p>
          </div>
        </ConversationEmptyState>

        <template v-for="(turn, turnIdx) in turns" :key="turn.id">
          <Message :from="turn.role">
            <MessageContent>
              <template v-if="turn.role === 'assistant'">
                <ChainOfThought v-if="(turn.toolCalls ?? []).length" class="mb-2">
                  <ChainOfThoughtHeader>{{
                    t("playground.processTrace", { count: (turn.toolCalls ?? []).length })
                  }}</ChainOfThoughtHeader>
                  <ChainOfThoughtContent>
                    <ChainOfThoughtStep
                      v-for="(call, callIdx) in turn.toolCalls ?? []"
                      :key="callIdx"
                      :label="call.name"
                      :status="
                        callIdx === (turn.toolCalls ?? []).length - 1 &&
                        sending &&
                        turnIdx === turns.length - 1
                          ? 'active'
                          : 'complete'
                      "
                      :description="call.success ? undefined : t('playground.toolFailed')"
                    >
                      <div class="space-y-1 text-xs">
                        <details class="group">
                          <summary
                            class="cursor-pointer text-muted-foreground hover:text-foreground select-none"
                          >
                            {{ t("playground.ioDetails") }}
                          </summary>
                          <ToolInput :input="call.arguments" class="mt-1" />
                          <ToolOutput
                            :output="call.success ? call.result_preview : undefined"
                            :error-text="call.success ? undefined : call.result_preview"
                          />
                        </details>
                      </div>
                    </ChainOfThoughtStep>
                  </ChainOfThoughtContent>
                </ChainOfThought>
                <Reasoning
                  v-if="turn.reasoning"
                  :is-streaming="sending && turnIdx === turns.length - 1 && !turn.content"
                  class="mb-2"
                >
                  <ReasoningTrigger />
                  <ReasoningContent :content="turn.reasoning" />
                </Reasoning>
                <MessageResponse v-if="turn.content" :content="turn.content" />
                <div
                  v-if="turn.content && turn.stats"
                  class="mt-2 flex items-center gap-1 text-muted-foreground"
                >
                  <button
                    type="button"
                    class="p-1 rounded hover:text-foreground cursor-pointer"
                    :aria-label="t('playground.copy')"
                    @click="handleCopy(turn)"
                  >
                    <Check v-if="copiedTurnId === turn.id" :size="13" />
                    <Copy v-else :size="13" />
                  </button>
                  <button
                    type="button"
                    class="p-1 rounded hover:text-foreground cursor-pointer"
                    :aria-label="t('playground.retry')"
                    @click="handleRetry(turnIdx)"
                  >
                    <RotateCcw :size="13" />
                  </button>
                  <span class="ml-2 text-[11px] tabular-nums">
                    {{
                      t("playground.statsLine", {
                        tools: turn.stats.tools,
                        seconds: turn.stats.seconds,
                      })
                    }}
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

    <PromptInput
      :key="composerRevision"
      :initial-input="input"
      class="mt-2"
      @submit="({ text }) => handleSend(text)"
    >
      <PromptInputBody>
        <PromptInputTextarea
          :disabled="sending"
          maxlength="4000"
          :placeholder="t('playground.placeholder')"
        />
      </PromptInputBody>
      <PromptInputFooter>
        <div v-if="models.length" class="flex items-center">
          <ModelSelector v-model:open="modelPickerOpen">
            <ModelSelectorTrigger
              class="inline-flex h-7 items-center gap-1 rounded-md border border-[var(--ep-border-color)] bg-transparent px-2 text-xs text-[var(--ep-text-color-secondary)] cursor-pointer hover:text-foreground"
              :aria-label="t('playground.modelPicker')"
            >
              {{ currentModelName }}
              <ChevronDown :size="12" />
            </ModelSelectorTrigger>
            <ModelSelectorContent>
              <ModelSelectorInput :placeholder="t('playground.modelPicker')" />
              <ModelSelectorList>
                <ModelSelectorEmpty>{{ t("playground.noModels") }}</ModelSelectorEmpty>
                <ModelSelectorGroup>
                  <ModelSelectorItem value="" @select="pickModel('')">
                    <span>{{ t("playground.defaultModel") }}</span>
                    <Check v-if="!selectedModelId" :size="13" class="ml-auto" />
                  </ModelSelectorItem>
                  <ModelSelectorItem
                    v-for="m in models"
                    :key="m.id"
                    :value="m.model_name"
                    @select="pickModel(m.id)"
                  >
                    <span>{{ m.model_name }}</span>
                    <Check v-if="m.id === selectedModelId" :size="13" class="ml-auto" />
                  </ModelSelectorItem>
                </ModelSelectorGroup>
              </ModelSelectorList>
            </ModelSelectorContent>
          </ModelSelector>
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
