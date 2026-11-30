<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import { useI18n } from "vue-i18n";
import { ElMessageBox } from "element-plus";
import { useLocalStorage } from "@vueuse/core";
import { useQuery } from "@tanstack/vue-query";
import {
  History,
  Maximize2,
  MessageCircleMore,
  Paperclip,
  Pencil,
  Plus,
  RotateCcw,
  Settings,
  Sparkles,
  Trash2,
  X,
} from "@lucide/vue";
import {
  assistantAccess,
  listAssistantCapabilities,
  listAssistantConversations,
} from "~/api/assistantChat";
import { notifyError } from "~/api/http";
import { previewAssistant, applyAssistantItem, type AssistantDraftItem } from "~/api/assistant";
import { assistantChatKeys } from "~/api/query-keys";
import { listSubjects, type SubjectVO } from "~/api/subject";
import { Suggestion, Suggestions } from "~/components/ai-elements/suggestion";
import ChatComposer from "~/components/chat/ChatComposer.vue";
import ChatTranscript from "~/components/chat/ChatTranscript.vue";
import { useAssistantChat } from "~/composables/useAssistantChat";
import { useAuthStore } from "~/stores/auth";
import {
  clampFabPos,
  defaultFabPos,
  DRAG_THRESHOLD,
  panelPlacement,
  parseFabPos,
  type Point,
  type Viewport,
} from "~/utils/fab-position";
import { assistantPage } from "./assistantRoute";

const { t } = useI18n();
const route = useRoute();
const router = useRouter();
const auth = useAuthStore();
const isAdmin = ref(false);
assistantAccess()
  .then((result) => {
    isAdmin.value = result.admin;
  })
  .catch(() => {});
const page = computed(() => assistantPage(route.path, route.params));
const prompts = computed(() =>
  page.value.kind === "general"
    ? ["suggestion1", "suggestion2", "suggestion3"]
    : [`prompts.${page.value.kind}.first`, `prompts.${page.value.kind}.second`],
);
const open = ref(false);
const showHistory = ref(false);

const savedFabPos = useLocalStorage<Point | null>("xiaoai.assistant.fabPos", null, {
  serializer: {
    read: parseFabPos,
    write: (value) => (value ? JSON.stringify(value) : ""),
  },
});
const viewport = ref<Viewport>({ width: window.innerWidth, height: window.innerHeight });
const fabPos = ref<Point>(
  clampFabPos(savedFabPos.value ?? defaultFabPos(viewport.value), viewport.value),
);

let fabDrag: {
  pointerId: number;
  startX: number;
  startY: number;
  originX: number;
  originY: number;
  moved: boolean;
} | null = null;
let fabDragged = false;

function onFabPointerDown(event: PointerEvent) {
  if (event.button !== 0) return;
  fabDragged = false;
  fabDrag = {
    pointerId: event.pointerId,
    startX: event.clientX,
    startY: event.clientY,
    originX: fabPos.value.x,
    originY: fabPos.value.y,
    moved: false,
  };
  (event.currentTarget as HTMLElement).setPointerCapture(event.pointerId);
}

function onFabPointerMove(event: PointerEvent) {
  const drag = fabDrag;
  if (!drag || drag.pointerId !== event.pointerId) return;
  const dx = event.clientX - drag.startX;
  const dy = event.clientY - drag.startY;
  if (!drag.moved && Math.hypot(dx, dy) < DRAG_THRESHOLD) return;
  drag.moved = true;
  fabPos.value = clampFabPos({ x: drag.originX + dx, y: drag.originY + dy }, viewport.value);
}

function onFabPointerUp(event: PointerEvent) {
  const drag = fabDrag;
  if (!drag || drag.pointerId !== event.pointerId) return;
  fabDrag = null;
  if (drag.moved) {
    fabDragged = true;
    savedFabPos.value = { ...fabPos.value };
  }
}

function togglePanel() {
  if (fabDragged) {
    fabDragged = false;
    return;
  }
  open.value = !open.value;
}

function openFullChat() {
  router.push({ path: "/chat", query: current.value ? { c: current.value } : {} });
}

const fabStyle = computed(() => ({
  left: `${fabPos.value.x}px`,
  top: `${fabPos.value.y}px`,
}));

const panelStyle = computed(() => {
  const placement = panelPlacement(fabPos.value, viewport.value);
  return {
    left: `${placement.left}px`,
    ...(placement.top !== undefined ? { top: `${placement.top}px` } : {}),
    ...(placement.bottom !== undefined ? { bottom: `${placement.bottom}px` } : {}),
    width: `${placement.width}px`,
    maxHeight: `${placement.maxHeight}px`,
  };
});

function onWindowResize() {
  viewport.value = { width: window.innerWidth, height: window.innerHeight };
  fabPos.value = clampFabPos(fabPos.value, viewport.value);
}

onMounted(() => window.addEventListener("resize", onWindowResize));
onUnmounted(() => window.removeEventListener("resize", onWindowResize));
const { data: capabilities } = useQuery({
  queryKey: computed(() => assistantChatKeys.capabilities(auth.user?.id, "platform")),
  queryFn: ({ signal }) => listAssistantCapabilities(signal, "platform"),
  enabled: computed(() => open.value && !!auth.user),
});

const historyFailed = ref(false);
const {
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
} = useAssistantChat({
  context: () => page.value.context,
  mode: "platform",
  historyChanged: () => {
    void loadHistory();
  },
  conversationDeleted: () => {
    showHistory.value = false;
  },
});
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

function startNewChat() {
  if (busy.value || loading.value) return;
  newChat();
  showHistory.value = false;
}

async function openConversation(id: string) {
  if (await resume(id)) showHistory.value = false;
}

function openSettings() {
  open.value = false;
  void router.push("/settings/assistant");
}
</script>

<template>
  <div class="floating-assistant">
    <transition name="fade-scale">
      <div
        v-if="open"
        class="chat-panel"
        :style="panelStyle"
        role="dialog"
        :aria-label="t('assistantChat.floatingTitle')"
      >
        <div class="chat-header">
          <div class="min-w-0">
            <div class="font-semibold text-[15px]">{{ t("assistantChat.floatingTitle") }}</div>
            <div v-if="current" class="truncate text-xs text-muted-foreground">{{ title }}</div>
          </div>
          <div class="flex items-center gap-1 shrink-0">
            <el-button
              link
              :disabled="busy || loading"
              :aria-label="t('assistantChat.newChat')"
              @click="startNewChat"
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
            <el-button link :aria-label="t('common.fullscreen')" @click="openFullChat">
              <Maximize2 :size="16" />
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
              @click="openConversation(item.id)"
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
          <ChatTranscript
            :turns="turns"
            :busy="busy"
            :loading="loading"
            :active-tool="activeTool"
            :draft="draft"
            :in-flight="inFlight"
            :notice="notice"
            :proposal-busy="proposalBusy"
            :conflicts="conflicts"
            :rerunning="rerunning"
            :rerun-results="rerunResults"
            :queries-disabled="capabilities?.mcp_enabled !== true"
            @decide="decide"
            @rerun="rerun"
          >
            <template #empty>
              <div class="flex flex-col items-center gap-2 px-6 py-10 text-center">
                <div
                  class="w-11 h-11 rounded-xl bg-[var(--ep-color-primary-light-9)] flex items-center justify-center"
                >
                  <Sparkles :size="20" class="text-[var(--ep-color-primary)]" />
                </div>
                <p class="text-sm font-semibold">{{ t("assistantChat.floatingEmptyTitle") }}</p>
                <p class="text-[13px] text-muted-foreground leading-relaxed max-w-[300px]">
                  {{ t("assistantChat.floatingEmpty") }}
                </p>
              </div>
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
            <template #after>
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
            </template>
          </ChatTranscript>

          <Suggestions v-if="!busy && !loading" class="px-3 py-1">
            <Suggestion
              v-for="prompt in prompts"
              :key="prompt"
              :suggestion="t(`assistantChat.${prompt}`)"
              @click="send(false, t(`assistantChat.${prompt}`))"
            />
          </Suggestions>

          <ChatComposer
            :key="composerRevision"
            :busy="busy"
            :loading="loading"
            :input="input"
            form-class="chat-input"
            @send="send(false, $event)"
            @stop="stop"
          >
            <template #tools>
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
            </template>
          </ChatComposer>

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
      :style="fabStyle"
      :aria-expanded="open"
      :aria-label="t('assistantChat.floatingTitle')"
      @click="togglePanel"
      @pointerdown="onFabPointerDown"
      @pointermove="onFabPointerMove"
      @pointerup="onFabPointerUp"
      @pointercancel="onFabPointerUp"
    >
      <MessageCircleMore :size="22" />
    </button>
  </div>
</template>

<style scoped>
.floating-assistant {
  display: contents;
}

.fab {
  position: fixed;
  z-index: 2000;
  transform: translate(-50%, -50%);
  width: 52px;
  height: 52px;
  border-radius: 50%;
  border: none;
  cursor: grab;
  user-select: none;
  touch-action: none;
  display: flex;
  align-items: center;
  justify-content: center;
  color: #fff;
  background: var(--xiaoai-blue, #2563eb);
  box-shadow: 0 6px 16px rgba(0, 0, 0, 0.18);
  transition: transform 0.15s ease;
}

.fab:hover {
  transform: translate(-50%, -50%) scale(1.06);
}

.fab:active {
  cursor: grabbing;
}

.chat-panel {
  position: fixed;
  z-index: 2000;
  width: 400px;
  max-width: calc(100vw - 16px);
  height: 600px;
  max-height: calc(100dvh - 48px);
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
  .fab {
    width: 44px;
    height: 44px;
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

:deep(.chat-input) {
  border: none;
  border-top: 1px solid var(--border);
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
