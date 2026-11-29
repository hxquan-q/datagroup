<script setup lang="ts">
import { nextTick, ref } from "vue";
import { useI18n } from "vue-i18n";
import { SendHorizonal, Wrench } from "@lucide/vue";
import { notifyError } from "~/api/http";
import {
  streamPlaygroundChat,
  type PlaygroundHistoryMessage,
  type PlaygroundToolCallTrace,
} from "~/api/mcp-playground";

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
const expandedTraces = ref<Set<string>>(new Set());
const scrollBox = ref<HTMLElement | null>(null);

function toggleTrace(turnIdx: number, callIdx: number) {
  const key = `${turnIdx}-${callIdx}`;
  if (expandedTraces.value.has(key)) {
    expandedTraces.value.delete(key);
  } else {
    expandedTraces.value.add(key);
  }
  expandedTraces.value = new Set(expandedTraces.value);
}

function traceKey(turnIdx: number, callIdx: number) {
  return `${turnIdx}-${callIdx}`;
}

async function scrollToBottom() {
  await nextTick();
  if (scrollBox.value) {
    scrollBox.value.scrollTop = scrollBox.value.scrollHeight;
  }
}

function handleEnter(event: Event | KeyboardEvent) {
  if ((event as KeyboardEvent).isComposing) return;
  event.preventDefault();
  handleSend();
}

async function handleSend() {
  const message = input.value.trim();
  if (!message || sending.value) return;
  input.value = "";
  sending.value = true;

  // Backend accepts at most 40 history entries; cap to the most recent exchanges.
  const history: PlaygroundHistoryMessage[] = turns.value.slice(-20).map((turn) => ({
    role: turn.role,
    content: turn.content,
  }));
  turns.value.push({ role: "user", content: message });
  await scrollToBottom();

  const turnCountBefore = turns.value.length - 1; // user turn already pushed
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
        scrollToBottom();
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
    }
    notifyError(error, t("playground.sendFailed"));
  } finally {
    sending.value = false;
    await scrollToBottom();
  }
}

function handleReset() {
  turns.value = [];
  expandedTraces.value = new Set();
}
</script>

<template>
  <div class="playground">
    <div class="playground-toolbar">
      <span class="playground-hint">{{ t("playground.hint") }}</span>
      <el-button link type="primary" :disabled="turns.length === 0" @click="handleReset">
        {{ t("playground.reset") }}
      </el-button>
    </div>

    <div ref="scrollBox" class="playground-messages">
      <el-empty
        v-if="turns.length === 0"
        :description="t('playground.empty')"
        :image-size="90"
      />
      <div
        v-for="(turn, turnIdx) in turns"
        :key="turnIdx"
        class="playground-turn"
        :class="turn.role"
      >
        <div class="playground-bubble">
          <div class="playground-content">{{ turn.content }}</div>
          <div v-if="turn.toolCalls && turn.toolCalls.length > 0" class="playground-traces">
            <div
              v-for="(call, callIdx) in turn.toolCalls"
              :key="callIdx"
              class="playground-trace"
            >
              <button
                type="button"
                class="playground-trace-header"
                @click="toggleTrace(turnIdx, callIdx)"
              >
                <el-icon class="trace-icon"><Wrench /></el-icon>
                <span class="trace-name font-mono">{{ call.name }}</span>
                <el-tag
                  :type="call.success ? 'success' : 'danger'"
                  size="small"
                  effect="plain"
                >
                  {{ call.success ? t("playground.traceOk") : t("playground.traceFailed") }}
                </el-tag>
              </button>
              <pre v-if="expandedTraces.has(traceKey(turnIdx, callIdx))" class="playground-trace-body">{{ call.result_preview }}</pre>
            </div>
          </div>
        </div>
      </div>
      <div v-if="sending" class="playground-turn assistant">
        <div class="playground-bubble playground-thinking">
          {{ t("playground.thinking") }}
        </div>
      </div>
    </div>

    <div class="playground-input-row">
      <el-input
        v-model="input"
        type="textarea"
        :rows="2"
        resize="none"
        :placeholder="t('playground.placeholder')"
        @keydown.enter.exact="handleEnter"
      />
      <el-button
        type="primary"
        :icon="SendHorizonal"
        :loading="sending"
        :disabled="!input.trim()"
        class="playground-send"
        @click="handleSend"
      >
        {{ t("playground.send") }}
      </el-button>
    </div>
  </div>
</template>

<style scoped>
.playground {
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 420px;
  gap: 12px;
}

.playground-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-shrink: 0;
}

.playground-hint {
  font-size: 12px;
  color: var(--ep-text-color-secondary);
}

.playground-messages {
  flex: 1;
  min-height: 240px;
  max-height: 520px;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 4px 2px;
}

.playground-turn {
  display: flex;
}

.playground-turn.user {
  justify-content: flex-end;
}

.playground-bubble {
  max-width: 78%;
  padding: 10px 14px;
  border-radius: 10px;
  font-size: 13px;
  line-height: 1.6;
  white-space: pre-wrap;
  word-break: break-word;
}

.playground-turn.user .playground-bubble {
  background: var(--ep-color-primary);
  color: var(--ep-color-white);
}

.playground-turn.assistant .playground-bubble {
  background: var(--ep-fill-color-light);
  color: var(--ep-text-color-primary);
}

.playground-thinking {
  color: var(--ep-text-color-secondary);
  font-size: 12px;
}

.playground-traces {
  margin-top: 8px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.playground-trace-header {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 4px 8px;
  border: 1px solid var(--ep-border-color-lighter);
  border-radius: 6px;
  background: var(--ep-bg-color);
  cursor: pointer;
  font-size: 12px;
  color: var(--ep-text-color-regular);
}

.trace-icon {
  color: var(--ep-color-primary);
}

.trace-name {
  font-size: 12px;
}

.playground-trace-body {
  margin: 4px 0 0;
  padding: 8px 10px;
  max-height: 200px;
  overflow: auto;
  border-radius: 6px;
  background: var(--ep-fill-color-darker);
  font-family: ui-monospace, monospace;
  font-size: 11px;
  color: var(--ep-text-color-secondary);
  white-space: pre-wrap;
  word-break: break-all;
}

.playground-input-row {
  display: flex;
  align-items: flex-end;
  gap: 8px;
  flex-shrink: 0;
}

.playground-input-row :deep(.el-textarea) {
  flex: 1;
}

.playground-send {
  flex-shrink: 0;
}
</style>
