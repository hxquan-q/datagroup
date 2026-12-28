<script setup lang="ts">
import ConversationPane from "~/components/layouts/ConversationPane.vue";
import { computed, nextTick, onBeforeUnmount, ref } from "vue";
import { useI18n } from "vue-i18n";
import { Check, ChevronDown, FlaskConical, History, RotateCcw, Trash2 } from "@lucide/vue";
import { Button } from "~/components/ui/button";
import { Popover, PopoverContent, PopoverTrigger } from "~/components/ui/popover";
import { confirm, confirmRequest } from "~/composables/confirm";
import { notifyError } from "~/api/http";
import { isCanceledError } from "~/api/error";
import { listAssistantCapabilities, type AssistantCapabilities } from "~/api/assistantChat";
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
const models = ref<AssistantCapabilities["models"]>([]);
const sessions = ref<PlaygroundSessionVO[]>([]);
const historyOpen = ref(false);
const historyList = ref<HTMLElement>();
const restoring = ref(false);

interface SessionWorkspace {
  id?: string;
  pendingSave: Promise<void>;
}

const createWorkspace = (id?: string): SessionWorkspace => ({ id, pendingSave: Promise.resolve() });
const knownWorkspaces = new Map<string, SessionWorkspace>();
let workspace = createWorkspace();
let restoreController: AbortController | undefined;
let listRevision = 0;
let disposed = false;

async function refreshSessions() {
  const revision = ++listRevision;
  try {
    const items = await listPlaygroundSessions(props.serviceId);
    if (!disposed && revision === listRevision) sessions.value = items;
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

function persistSession() {
  const owner = workspace;
  const transcript: StoredTurn[] = turns.value.map((turn) => ({
    role: turn.role,
    content: turn.content,
    reasoning: turn.reasoning,
    toolCalls: turn.toolCalls,
    stats: turn.stats,
  }));
  const title = (turns.value.find((turn) => turn.role === "user")?.content ?? "chat").slice(0, 60);
  const snapshot = JSON.stringify(transcript);

  // Each visible conversation keeps its own series of writes, including the first id allocation.
  owner.pendingSave = owner.pendingSave
    .then(async () => {
      const saved = await savePlaygroundSession(props.serviceId, title, snapshot, owner.id);
      owner.id = saved.id;
      knownWorkspaces.set(saved.id, owner);
      if (!disposed) void refreshSessions();
    })
    .catch(() => {
      /* persistence is best-effort */
    });
}

function cancelRestore() {
  restoreController?.abort();
  restoreController = undefined;
  restoring.value = false;
}

async function handleRestore(sessionId: string) {
  if (sending.value) return;
  restoreController?.abort();
  const controller = new AbortController();
  restoreController = controller;
  restoring.value = true;
  try {
    const existing = knownWorkspaces.get(sessionId);
    await existing?.pendingSave;
    if (controller.signal.aborted) return;
    const detail = await getPlaygroundSession(props.serviceId, sessionId, controller.signal);
    if (controller.signal.aborted) return;
    if (detail.id !== sessionId) throw new Error("Unexpected playground session identity");
    const stored = JSON.parse(detail.transcript ?? "[]") as StoredTurn[];
    const restored = stored.map((turn) => ({ ...turn, id: nextTurnId++ }));
    workspace = existing ?? createWorkspace(sessionId);
    knownWorkspaces.set(sessionId, workspace);
    turns.value = restored;
    historyOpen.value = false;
  } catch (error) {
    if (!controller.signal.aborted) notifyError(error, t("playground.sendFailed"));
  } finally {
    if (restoreController === controller) cancelRestore();
  }
}

async function handleDeleteSession(session: PlaygroundSessionVO, event: MouseEvent) {
  if (sending.value || restoring.value) return;
  const serviceId = props.serviceId;
  const sessionId = session.id;
  const trigger = event.currentTarget as HTMLElement;
  const accepted = await confirm({
    title: t("common.confirmDelete", { name: session.title }),
    confirmText: t("common.delete"),
    tone: "danger",
  });
  await nextTick();
  if (historyOpen.value && trigger.isConnected) trigger.focus();
  if (!accepted || disposed || props.serviceId !== serviceId || sending.value || restoring.value)
    return;
  try {
    await knownWorkspaces.get(sessionId)?.pendingSave;
    await deletePlaygroundSession(serviceId, sessionId);
    knownWorkspaces.delete(sessionId);
    if (workspace.id === sessionId) workspace = createWorkspace();
    const index = sessions.value.findIndex((item) => item.id === sessionId);
    await refreshSessions();
    await nextTick();
    if (historyOpen.value && !trigger.isConnected && document.activeElement === document.body) {
      const buttons = historyList.value?.querySelectorAll<HTMLButtonElement>("[data-restore]");
      if (buttons?.length) buttons[Math.max(0, Math.min(index, buttons.length - 1))]?.focus();
      else historyOpen.value = false;
    }
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  }
}
const selectedModelId = ref("");
(async () => {
  try {
    models.value = (await listAssistantCapabilities()).models;
  } catch {
    /* Without the list the picker stays hidden and the server's default model answers. */
  }
})();
const reasoningEffort = computed(
  () =>
    models.value.find((m) => m.id === selectedModelId.value)?.default_reasoning_effort || undefined,
);
const modelPickerOpen = ref(false);
const currentModelName = computed(() => {
  const hit = models.value.find((m) => m.id === selectedModelId.value);
  return hit ? hit.name : t("playground.defaultModel");
});
function pickModel(id: string) {
  selectedModelId.value = id;
  modelPickerOpen.value = false;
}
const input = ref("");
const sending = ref(false);
const emptySession = computed(() => !turns.value.length && !sending.value && !restoring.value);
const composerRevision = ref(0);
let nextTurnId = 1;
let activeAbort: AbortController | null = null;

async function handleSend(text?: string) {
  const message = (text ?? input.value).trim();
  if (!message || sending.value || restoring.value) return;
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
      },
      activeAbort.signal,
      selectedModelId.value || undefined,
      reasoningEffort.value,
    );
    if (
      assistantTurn() &&
      !assistantTurn()!.content &&
      (assistantTurn()!.toolCalls ?? []).length === 0
    ) {
      assistantTurn()!.content = t("playground.emptyReply");
    }
  } catch (error) {
    if (!isCanceledError(error)) {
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

onBeforeUnmount(() => {
  disposed = true;
  handleStop();
  cancelRestore();
});

function handleReset() {
  if (sending.value) return;
  cancelRestore();
  turns.value = [];
  workspace = createWorkspace();
}

function handleRetry(turnIdx: number) {
  if (sending.value || restoring.value) return;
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
  <ConversationPane class="playground-conversation" :class="{ 'is-empty': emptySession }">
    <template #toolbar>
      <Popover v-model:open="historyOpen">
        <PopoverTrigger as-child>
          <Button type="button" variant="link">
            <History :size="16" :stroke-width="1.75" aria-hidden="true" />
            {{ t("playground.history") }}
          </Button>
        </PopoverTrigger>
        <PopoverContent
          align="end"
          class="w-[min(300px,92vw)] p-2"
          :aria-label="t('playground.history')"
          @interact-outside="confirmRequest && $event.preventDefault()"
        >
          <div ref="historyList" class="max-h-72 overflow-auto">
            <p v-if="!sessions.length" class="px-1 py-2 text-xs text-muted-foreground">
              {{ t("playground.noHistory") }}
            </p>
            <div v-for="session in sessions" :key="session.id" class="flex items-center gap-1">
              <Button
                type="button"
                variant="ghost"
                class="min-w-0 flex-1 justify-start px-2"
                data-restore
                :title="session.title"
                :disabled="sending"
                @click="handleRestore(session.id)"
              >
                <span class="truncate">{{ session.title }}</span>
              </Button>
              <Button
                type="button"
                variant="ghost"
                size="icon"
                class="hover:text-destructive"
                :aria-label="t('playground.deleteNamed', { name: session.title })"
                :disabled="sending || restoring"
                @click="handleDeleteSession(session, $event)"
              >
                <Trash2 :stroke-width="1.75" aria-hidden="true" />
              </Button>
            </div>
          </div>
        </PopoverContent>
      </Popover>
      <Button
        type="button"
        variant="link"
        :disabled="sending || (turns.length === 0 && !restoring)"
        @click="handleReset"
      >
        <RotateCcw :size="16" :stroke-width="1.75" aria-hidden="true" />
        {{ t("playground.reset") }}
      </Button>
    </template>

    <Conversation :class="emptySession ? 'mt-auto flex-none' : 'min-h-0 flex-1'">
      <ConversationContent class="mx-auto w-full max-w-4xl" :class="{ 'p-0': emptySession }">
        <ConversationEmptyState
          v-if="!turns.length && !sending"
          class="size-auto items-start justify-start px-4 py-4 text-left"
        >
          <div class="flex min-w-0 items-start gap-3">
            <FlaskConical
              :size="18"
              class="mt-1 shrink-0 text-(--ink-secondary)"
              aria-hidden="true"
            />
            <div class="min-w-0">
              <h2 class="m-0 text-body font-semibold">{{ t("playground.emptyTitle") }}</h2>
              <p class="m-0 mt-1 text-xs leading-relaxed text-(--ink-secondary)">
                {{ t("playground.empty") }}
              </p>
            </div>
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
                  <CopyButton :text="turn.content" :label="t('playground.copy')" />
                  <button
                    type="button"
                    class="p-1 rounded hover:text-foreground cursor-pointer"
                    :aria-label="t('playground.retry')"
                    @click="handleRetry(turnIdx)"
                  >
                    <RotateCcw :size="13" aria-hidden="true" />
                  </button>
                  <span class="ml-2 text-xs tabular-nums">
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

    <Suggestions v-if="emptySession" class="mx-auto w-full max-w-4xl px-4 py-1">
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
      class="mx-auto mt-2 w-full max-w-4xl px-4 pb-4"
      @submit="({ text }) => handleSend(text)"
    >
      <PromptInputBody>
        <PromptInputTextarea
          :disabled="sending || restoring"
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
              <ChevronDown :size="12" aria-hidden="true" />
            </ModelSelectorTrigger>
            <ModelSelectorContent>
              <ModelSelectorInput :placeholder="t('playground.modelPicker')" />
              <ModelSelectorList>
                <ModelSelectorEmpty>{{ t("playground.noModels") }}</ModelSelectorEmpty>
                <ModelSelectorGroup>
                  <ModelSelectorItem value="" @select="pickModel('')">
                    <span>{{ t("playground.defaultModel") }}</span>
                    <Check v-if="!selectedModelId" :size="13" class="ml-auto" aria-hidden="true" />
                  </ModelSelectorItem>
                  <ModelSelectorItem
                    v-for="m in models"
                    :key="m.id"
                    :value="m.name"
                    @select="pickModel(m.id)"
                  >
                    <span>{{ m.name }}</span>
                    <Check
                      v-if="m.id === selectedModelId"
                      :size="13"
                      class="ml-auto"
                      aria-hidden="true"
                    />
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
          class="inline-flex items-center gap-1 rounded-md border border-[var(--ep-border-color)] px-2.5 py-1 text-xs text-[var(--ep-text-color-secondary)] hover:text-[var(--brand-link)] hover:border-[var(--ep-color-primary-light-5)] cursor-pointer"
          :aria-label="t('playground.stop')"
          @click="handleStop"
        >
          {{ t("playground.stop") }}
        </button>
        <PromptInputSubmit v-else :disabled="restoring" :status="'ready'" />
      </PromptInputFooter>
    </PromptInput>
  </ConversationPane>
</template>

<style scoped>
.playground-conversation {
  height: 100%;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-panel);
  background: var(--surface-default);
}

.playground-conversation.is-empty > :last-child {
  margin-block-end: auto;
}
</style>
