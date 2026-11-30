<script setup lang="ts">
import { computed, nextTick, ref, watch } from "vue";
import { useQuery, useQueryClient } from "@tanstack/vue-query";
import { refDebounced, until } from "@vueuse/core";
import { History, PlugZap } from "@lucide/vue";
import { ElMessage, ElMessageBox } from "element-plus";
import { useI18n } from "vue-i18n";
import { useRoute, useRouter } from "vue-router";
import {
  listAssistantConversations,
  setAssistantFeedback,
  type AssistantFeedback,
  type AssistantTurn,
} from "~/api/assistantChat";
import { notifyError } from "~/api/http";
import { listMcpServices, type McpServiceVO } from "~/api/mcp-service";
import { assistantChatKeys } from "~/api/query-keys";
import { Suggestion } from "~/components/ai-elements/suggestion";
import ChatComposer from "~/components/chat/ChatComposer.vue";
import ChatHistory from "~/components/chat/ChatHistory.vue";
import ChatTranscript from "~/components/chat/ChatTranscript.vue";
import { useAssistantChat } from "~/composables/useAssistantChat";
import { useAuthStore } from "~/stores/auth";
import { copyToClipboard } from "~/utils/clipboard";

const { t } = useI18n();
const route = useRoute();
const router = useRouter();
const queryClient = useQueryClient();
const auth = useAuthStore();
const requestedId = computed(() => (typeof route.query.c === "string" ? route.query.c : undefined));
const search = ref("");
const keyword = refDebounced(
  computed(() => search.value.trim()),
  250,
);
const historyOpen = ref(false);
const loadFailed = ref(false);
const loadAttempt = ref(0);
const serviceId = ref<string>();
const editTarget = ref<AssistantTurn>();
const editedText = ref("");
const editorOpen = ref(false);
const feedbackPending = ref(new Set<string>());
const historyControl = ref<{ $el: HTMLElement }>();
const prompts = ["suggestion1", "suggestion2", "suggestion3"] as const;

const history = useQuery({
  queryKey: computed(() => assistantChatKeys.history(auth.user?.id, keyword.value)),
  queryFn: ({ signal }) => listAssistantConversations(keyword.value || undefined, signal),
  enabled: computed(() => !!auth.user),
});
const services = useQuery({
  queryKey: computed(() => assistantChatKeys.services(auth.user?.id)),
  queryFn: async ({ signal }) => {
    const items: McpServiceVO[] = [];
    for (let page = 1; ; page++) {
      const response = await listMcpServices(page, 100, undefined, undefined, signal, true);
      items.push(...response.data);
      if (items.length >= response.total || response.data.length === 0) return items;
    }
  },
  enabled: computed(() => !!auth.user),
});

const {
  busy,
  loading,
  current,
  currentTitle,
  turns,
  visibleTurns,
  transcriptRevision,
  trace,
  draft,
  inFlight,
  input,
  notice,
  composerRevision,
  conflicts,
  proposalBusy,
  rerunResults,
  rerunning,
  decide,
  editConversation,
  newChat,
  resume,
  rerun,
  send,
  stop,
} = useAssistantChat({
  traceEnabled: true,
  context: () => (serviceId.value ? { mcp_service_id: serviceId.value } : undefined),
  historyChanged: () => {
    void queryClient.invalidateQueries({ queryKey: assistantChatKeys.histories(auth.user?.id) });
  },
  conversationCreated: (id) => {
    void navigate(id, true);
  },
  conversationDeleted: () => {
    void navigate(undefined, true);
  },
});
const switching = computed(() => requestedId.value !== current.value && !busy.value);
const unavailable = computed(() => switching.value && loadFailed.value);
const title = computed(
  () =>
    history.data.value?.find(({ id }) => id === current.value)?.title ??
    currentTitle.value ??
    (current.value ? t("assistantChat.untitled") : t("assistantChat.title")),
);
const replacedCount = computed(() => (editTarget.value ? laterTurns(editTarget.value) : 0));

watch(
  [requestedId, loadAttempt],
  async ([id], _, onCleanup) => {
    if (id === current.value) return;
    const controller = new AbortController();
    onCleanup(() => controller.abort());
    historyOpen.value = false;
    editorOpen.value = false;
    loadFailed.value = false;
    if (busy.value) {
      stop();
      await until(busy).toBe(false);
      if (controller.signal.aborted) return;
    }
    serviceId.value = undefined;
    if (id) {
      const ok = await resume(id, controller.signal);
      if (!controller.signal.aborted) loadFailed.value = !ok;
    } else newChat(true);
  },
  { immediate: true },
);

watch(services.data, (items) => {
  if (items && !items.some(({ id }) => id === serviceId.value)) serviceId.value = undefined;
});

function navigate(id?: string, replace = false) {
  const destination = { path: "/chat", query: id ? { c: id } : {} };
  return replace ? router.replace(destination) : router.push(destination);
}

function startNew() {
  historyOpen.value = false;
  if (requestedId.value) void navigate();
  else {
    newChat(true);
    serviceId.value = undefined;
  }
}

function selectConversation(id: string) {
  historyOpen.value = false;
  void navigate(id);
}

async function closeHistory() {
  historyOpen.value = false;
  await nextTick();
  historyControl.value?.$el.focus();
}

function laterTurns(turn: AssistantTurn) {
  const index = turns.value.findIndex(({ id }) => id === turn.id);
  return index < 0 ? 0 : turns.value.length - index - 1;
}

async function retry(turn: AssistantTurn) {
  const id = current.value;
  const count = laterTurns(turn);
  if (count) {
    try {
      await ElMessageBox.confirm(
        t("assistantChat.replaceWarning", { count }),
        t("assistantChat.replaceTitle"),
        {
          type: "warning",
          confirmButtonText: t("assistantChat.replaceConfirm"),
          cancelButtonText: t("common.cancel"),
        },
      );
    } catch {
      return;
    }
  }
  if (current.value === id) await send(true, turn.message, turn.id);
}

function openEditor(turn: AssistantTurn) {
  editTarget.value = turn;
  editedText.value = turn.message;
  editorOpen.value = true;
}

function resend() {
  if (!editTarget.value) return;
  editorOpen.value = false;
  void send(false, editedText.value, editTarget.value.id);
}

async function copyReply(turn: AssistantTurn) {
  if (turn.reply && (await copyToClipboard(turn.reply))) {
    ElMessage.success(t("assistantChat.copiedReply"));
  } else ElMessage.error(t("assistantChat.copyFailed"));
}

async function feedback(turn: AssistantTurn, rating: NonNullable<AssistantFeedback>) {
  const id = turn.reply_id;
  if (!id || feedbackPending.value.has(id)) return;
  const next = turn.feedback === rating ? null : rating;
  feedbackPending.value.add(id);
  try {
    await setAssistantFeedback(id, next);
    turn.feedback = next;
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    feedbackPending.value.delete(id);
  }
}
</script>

<template>
  <div class="chat-workspace">
    <ChatHistory
      v-model="search"
      class="chat-history"
      :class="{ 'is-open': historyOpen }"
      :items="history.data.value ?? []"
      :active-id="requestedId"
      :busy="busy || loading"
      :loading="history.isPending.value"
      :failed="history.isError.value"
      @create="startNew"
      @select="selectConversation"
      @manage="editConversation"
      @reload="history.refetch()"
      @close="closeHistory"
      @keydown.esc.stop="closeHistory"
    />
    <section
      class="chat-main"
      :class="{ 'history-open': historyOpen }"
      aria-labelledby="chat-title"
    >
      <header class="chat-header">
        <el-button
          ref="historyControl"
          class="history-control"
          text
          :aria-label="t('assistantChat.history')"
          :aria-expanded="historyOpen"
          aria-controls="chat-history"
          @click="historyOpen = !historyOpen"
        >
          <History :size="19" />
        </el-button>
        <h1 id="chat-title" class="truncate text-sm font-semibold">
          {{ switching ? t("assistantChat.title") : title }}
        </h1>
      </header>

      <div v-if="unavailable" class="grid flex-1 place-content-center gap-3 px-6 text-center">
        <p>{{ t("assistantChat.unavailable") }}</p>
        <div class="flex flex-wrap justify-center gap-2">
          <el-button @click="loadAttempt++">{{ t("common.refresh") }}</el-button>
          <el-button plain type="primary" @click="startNew">{{
            t("assistantChat.newChat")
          }}</el-button>
        </div>
      </div>
      <template v-else>
        <ChatTranscript
          :key="transcriptRevision"
          :turns="visibleTurns"
          :busy="busy"
          :loading="loading || switching"
          active-tool=""
          :trace="trace"
          :draft="draft"
          :in-flight="inFlight"
          :notice="notice"
          :proposal-busy="proposalBusy"
          :conflicts="conflicts"
          :rerunning="rerunning"
          :rerun-results="rerunResults"
          :feedback-pending="feedbackPending"
          content-class="mx-auto w-full max-w-3xl gap-6 px-5 py-6 sm:px-6"
          full-page
          @decide="decide"
          @rerun="rerun"
          @copy="copyReply"
          @edit="openEditor"
          @retry="retry"
          @feedback="feedback"
        >
          <template #empty>
            <div class="mx-auto flex max-w-xl flex-col items-center gap-3 py-8 text-center">
              <h2 class="text-2xl font-semibold leading-tight sm:text-3xl">
                {{ t("assistantChat.welcome") }}
              </h2>
              <p class="text-sm leading-relaxed text-muted-foreground">
                {{ t("assistantChat.welcomeDetail") }}
              </p>
              <div class="mt-3 flex flex-wrap justify-center gap-2">
                <Suggestion
                  v-for="prompt in prompts"
                  :key="prompt"
                  :suggestion="t(`assistantChat.${prompt}`)"
                  @click="send(false, t(`assistantChat.${prompt}`))"
                />
              </div>
            </div>
          </template>
        </ChatTranscript>
        <div class="chat-composer">
          <ChatComposer
            :key="composerRevision"
            :busy="busy"
            :loading="loading || switching"
            :input="input"
            @send="send(false, $event)"
            @stop="stop"
          >
            <template #tools>
              <el-select
                v-model="serviceId"
                class="service-select"
                clearable
                filterable
                size="small"
                :aria-label="t('assistantChat.service')"
                :placeholder="t('assistantChat.service')"
                :no-data-text="t('assistantChat.noServices')"
                :loading="services.isPending.value"
                :disabled="busy || loading || switching || services.isError.value"
              >
                <template #prefix><PlugZap :size="14" /></template>
                <el-option
                  v-for="item in services.data.value"
                  :key="item.id"
                  :value="item.id"
                  :label="item.name"
                />
              </el-select>
              <el-button
                v-if="services.isError.value"
                link
                size="small"
                type="primary"
                @click="services.refetch()"
                >{{ t("assistantChat.serviceFailed") }} · {{ t("common.refresh") }}</el-button
              >
            </template>
          </ChatComposer>
        </div>
      </template>
    </section>
    <el-dialog v-model="editorOpen" :title="t('assistantChat.editTurn')" width="min(36rem, 92vw)">
      <el-input
        v-model="editedText"
        :aria-label="t('assistantChat.message')"
        type="textarea"
        :rows="5"
        maxlength="8000"
      />
      <p v-if="replacedCount" class="mt-3 text-sm text-[var(--ep-color-warning-dark-2)]">
        {{ t("assistantChat.replaceWarning", { count: replacedCount }) }}
      </p>
      <template #footer>
        <el-button @click="editorOpen = false">{{ t("common.cancel") }}</el-button>
        <el-button
          type="primary"
          :disabled="busy || !editedText.trim() || editedText.trim() === editTarget?.message"
          @click="resend"
        >
          {{ t(replacedCount ? "assistantChat.replaceConfirm" : "assistantChat.resend") }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.chat-workspace {
  position: relative;
  display: grid;
  grid-template-columns: 15rem minmax(0, 1fr);
  height: 100%;
  min-height: 0;
  background: var(--background);
}

.chat-history {
  border-right: 1px solid var(--border);
}

.chat-main {
  min-width: 0;
  min-height: 0;
  display: flex;
  flex-direction: column;
}

.chat-header {
  display: flex;
  min-height: 3.5rem;
  align-items: center;
  gap: 0.75rem;
  padding: 0.5rem 1.25rem;
  border-bottom: 1px solid var(--border);
}

.history-control {
  display: none;
}

.chat-composer {
  width: 100%;
  max-width: 48rem;
  margin-inline: auto;
  padding: 0 1.25rem 1rem;
}

.service-select {
  width: min(12rem, 55vw);
}

@media (max-width: 960px) {
  .chat-workspace {
    grid-template-columns: minmax(0, 1fr);
  }

  .chat-history:not(.is-open),
  .chat-main.history-open {
    display: none;
  }

  .history-control {
    display: inline-flex;
  }
}
</style>
