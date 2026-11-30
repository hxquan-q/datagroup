<script setup lang="ts">
import { ref } from "vue";
import { useI18n } from "vue-i18n";
import { FlaskConical, RotateCcw } from "@lucide/vue";
import { notifyError } from "~/api/http";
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
import { Tool, ToolContent, ToolHeader, ToolOutput } from "~/components/ai-elements/tool";

const props = defineProps<{ serviceId: string }>();
const { t } = useI18n();

interface ChatTurn {
  role: "user" | "assistant";
  content: string;
  toolCalls?: PlaygroundToolCallTrace[];
}

const turns = ref<ChatTurn[]>([]);
const input = ref("");
const sending = ref(false);
const inFlight = ref("");
const composerRevision = ref(0);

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
  inFlight.value = message;

  // Backend accepts at most 40 history entries; cap to the most recent exchanges.
  const history: PlaygroundHistoryMessage[] = turns.value.slice(-20).map((turn) => ({
    role: turn.role,
    content: turn.content,
  }));
  turns.value.push({ role: "user", content: message });

  const turnCountBefore = turns.value.length - 1;
  turns.value.push({ role: "assistant", content: "", toolCalls: [] });
  const assistantIdx = turns.value.length - 1;
  const assistantTurn = () => turns.value[assistantIdx] as ChatTurn | undefined;
  try {
    let failed: string | null = null;
    await streamPlaygroundChat(props.serviceId, message, history, {
      onTrace: (trace) => {
        if (!assistantTurn()) return;
        assistantTurn()!.toolCalls!.push({
          name: trace.name,
          arguments: {},
          success: trace.success,
          result_preview: trace.preview,
        });
      },
      onDone: (resp) => {
        if (!assistantTurn()) return;
        assistantTurn()!.content = resp.reply || t("playground.emptyReply");
        assistantTurn()!.toolCalls = (resp.tool_calls ?? []).length > 0 ? resp.tool_calls : assistantTurn()!.toolCalls;
      },
      onError: (message) => {
        failed = message;
      },
    });
    if (failed) {
      throw new Error(failed);
    }
    if (assistantTurn() && !assistantTurn()!.content && (assistantTurn()!.toolCalls ?? []).length === 0) {
      assistantTurn()!.content = t("playground.emptyReply");
    }
  } catch (error) {
    if (turns.value.length > turnCountBefore) {
      turns.value = turns.value.slice(0, turnCountBefore);
      input.value = message;
      composerRevision.value++;
    }
    notifyError(error, t("playground.sendFailed"));
  } finally {
    sending.value = false;
    inFlight.value = "";
  }
}

function handleReset() {
  turns.value = [];
}
</script>

<template>
  <div class="flex flex-col h-full min-h-[420px] max-w-3xl mx-auto w-full">
    <div class="flex items-center justify-between pb-2 flex-shrink-0">
      <span class="text-xs text-[var(--ep-text-color-secondary)]">{{ t("playground.hint") }}</span>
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

        <template v-for="(turn, turnIdx) in turns" :key="turnIdx">
          <Message :from="turn.role">
            <MessageContent>
              <template v-if="turn.role === 'assistant'">
                <Tool v-for="(call, callIdx) in turn.toolCalls ?? []" :key="callIdx" class="mb-2">
                  <ToolHeader
                    :type="toolType(call.name)"
                    :state="toolState(call)"
                  />
                  <ToolContent>
                    <ToolOutput :output="call.success ? call.result_preview : undefined" :error-text="call.success ? undefined : call.result_preview" />
                  </ToolContent>
                </Tool>
                <MessageResponse v-if="turn.content" :content="turn.content" />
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
      <PromptInputFooter class="justify-end">
        <PromptInputSubmit :disabled="sending" :status="sending ? 'streaming' : 'ready'" />
      </PromptInputFooter>
    </PromptInput>
  </div>
</template>
