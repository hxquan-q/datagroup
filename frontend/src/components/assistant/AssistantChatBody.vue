<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import { useI18n } from "vue-i18n";
import { ElMessageBox } from "element-plus";
import { useQuery } from "@tanstack/vue-query";
import {
  History,
  Maximize2,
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
import { assistantPage } from "./assistantRoute";

interface Props {
  open: boolean;
}
const props = defineProps<Props>();
const emit = defineEmits<{ close: [] }>();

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
const showHistory = ref(false);

const { data: capabilities } = useQuery({
  queryKey: computed(() => assistantChatKeys.capabilities(auth.user?.id, "platform")),
  queryFn: ({ signal }) => listAssistantCapabilities(signal, "platform"),
  enabled: computed(() => props.open && !!auth.user),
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

watch(
  () => props.open,
  (value) => {
    if (value) void loadHistory();
  },
  { immediate: true },
);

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
  emit("close");
  void router.push("/settings/assistant");
}
</script>

<template>
  <div class="assistant-body">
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
        <el-button
          link
          :aria-label="t('common.fullscreen')"
          @click="router.push({ path: '/chat', query: current ? { c: current } : {} })"
        >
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
        <el-button link :aria-label="t('assistantChat.close')" @click="emit('close')">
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
              class="w-11 h-11 rounded-control bg-[var(--surface-subtle)] flex items-center justify-center"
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
          <input ref="filePicker" type="file" accept=".xlsx" class="hidden" @change="onDictFile" />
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
</template>

<style scoped>
.assistant-body {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-width: 0;
  height: 100%;
  min-height: 0;
  background: var(--background);
}

.chat-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 10px 14px;
  border-bottom: 1px solid var(--border);
  flex-shrink: 0;
}

@media (width < 768px) {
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
</style>
