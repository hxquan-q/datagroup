<script setup lang="ts">
import { computed, defineAsyncComponent, nextTick, ref, shallowRef, watch } from "vue";
import { useQuery, useQueryClient } from "@tanstack/vue-query";
import { refDebounced, until, useLocalStorage, useMediaQuery } from "@vueuse/core";
import { AtSign, BrainCircuit, Cpu, PanelLeftClose, PanelLeftOpen, Slash } from "@lucide/vue";
import { ElMessage, ElMessageBox } from "element-plus";
import { useI18n } from "vue-i18n";
import { useRoute, useRouter } from "vue-router";
import {
  listAssistantCapabilities,
  listAssistantConversations,
  setAssistantFeedback,
  type AssistantFeedback,
  type AssistantReasoningEffort,
  type AssistantTurn,
} from "~/api/assistantChat";
import { notifyError } from "~/api/http";
import { listMcpServices, type McpServiceVO } from "~/api/mcp-service";
import { assistantChatKeys } from "~/api/query-keys";
import { Suggestion } from "~/components/ai-elements/suggestion";
import ChatCommandTextarea from "~/components/chat/ChatCommandTextarea.vue";
import ChatComposer from "~/components/chat/ChatComposer.vue";
import ChatHistory from "~/components/chat/ChatHistory.vue";
import ChatTranscript from "~/components/chat/ChatTranscript.vue";
import type { ChatArtifact } from "~/components/chat/rich/chatArtifact";
import { useAssistantChat } from "~/composables/useAssistantChat";
import { useAuthStore } from "~/stores/auth";
import { assistantReportPlainText } from "~/components/assistant/assistantReport";
import { copyToClipboard } from "~/utils/clipboard";

const ChatArtifactPanel = defineAsyncComponent(
  () => import("~/components/chat/rich/ChatArtifactPanel.vue"),
);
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
const compactHistory = useMediaQuery("(max-width: 960px)");
const historyCollapsed = useLocalStorage("xiaoai.chat.history-collapsed", false);
const historyVisible = computed(() =>
  compactHistory.value ? historyOpen.value : !historyCollapsed.value,
);
const historyPanel = ref<InstanceType<typeof ChatHistory>>();
const commandInput = ref<InstanceType<typeof ChatCommandTextarea>>();
const loadFailed = ref(false);
const loadAttempt = ref(0);
const serviceId = ref<string>();
const modelId = ref<string>();
const reasoningEffort = ref<AssistantReasoningEffort>();
const editTarget = ref<AssistantTurn>();
const editedText = ref("");
const editorOpen = ref(false);
const feedbackPending = ref(new Set<string>());
const historyControl = ref<{ $el: HTMLElement }>();
const artifact = shallowRef<ChatArtifact>();
const artifactRegion = ref<HTMLElement>();
const replacesMain = useMediaQuery("(max-width: 1279px)");
const previewOnly = computed(() => !!artifact.value && replacesMain.value);
let previewOpener: HTMLElement | undefined;
const prompts = ["suggestion1", "suggestion2", "suggestion3"] as const;

const history = useQuery({
  queryKey: computed(() => assistantChatKeys.history(auth.user?.id, keyword.value)),
  queryFn: ({ signal }) => listAssistantConversations(keyword.value || undefined, signal),
  enabled: computed(() => !!auth.user),
});
const capabilities = useQuery({
  queryKey: computed(() => assistantChatKeys.capabilities(auth.user?.id)),
  queryFn: ({ signal }) => listAssistantCapabilities(signal),
  enabled: computed(() => !!auth.user),
});
const commandsEnabled = computed(() => capabilities.data.value?.commands_enabled === true);
const mcpEnabled = computed(() => capabilities.data.value?.mcp_enabled === true);
const models = computed(() => capabilities.data.value?.models ?? []);
const effectiveModel = computed(() =>
  modelId.value
    ? models.value.find(({ id }) => id === modelId.value)
    : models.value.find(({ is_default }) => is_default),
);
const efforts = computed(() => effectiveModel.value?.reasoning_efforts ?? []);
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
  enabled: computed(() => !!auth.user && mcpEnabled.value),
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
  context: () =>
    mcpEnabled.value && serviceId.value ? { mcp_service_id: serviceId.value } : undefined,
  modelOptions: () => ({ model_id: modelId.value, reasoning_effort: reasoningEffort.value }),
  historyChanged: () => {
    void queryClient.invalidateQueries({ queryKey: assistantChatKeys.histories(auth.user?.id) });
  },
  conversationCreated: (id) => {
    if (router.currentRoute.value.path === "/chat" && !requestedId.value) void navigate(id, true);
  },
  conversationDeleted: () => {
    clearPreview();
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
    clearPreview();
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

watch(mcpEnabled, (enabled) => {
  if (!enabled) serviceId.value = undefined;
});

watch(models, (items) => {
  if (modelId.value && !items.some(({ id }) => id === modelId.value)) modelId.value = undefined;
});

watch(
  () => effectiveModel.value?.id,
  () => {
    reasoningEffort.value = undefined;
  },
);

watch(efforts, () => {
  if (reasoningEffort.value && !efforts.value.includes(reasoningEffort.value))
    reasoningEffort.value = undefined;
});

watch(services.data, (items) => {
  if (items && !items.some(({ id }) => id === serviceId.value)) serviceId.value = undefined;
});

function navigate(id?: string, replace = false) {
  const destination = { path: "/chat", query: id ? { c: id } : {} };
  return replace ? router.replace(destination) : router.push(destination);
}

function startNew() {
  clearPreview();
  if (compactHistory.value && historyOpen.value) void closeHistory();
  if (requestedId.value) void navigate();
  else {
    newChat(true);
    serviceId.value = undefined;
  }
}

function selectConversation(id: string) {
  if (compactHistory.value && historyOpen.value) void closeHistory();
  void navigate(id);
}

async function toggleHistory() {
  if (historyVisible.value) {
    await closeHistory();
    return;
  }
  if (compactHistory.value) historyOpen.value = true;
  else historyCollapsed.value = false;
  await nextTick();
  historyPanel.value?.focusSearch();
}

async function closeHistory() {
  if (compactHistory.value) historyOpen.value = false;
  else historyCollapsed.value = true;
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
  if (current.value === id) {
    clearPreview();
    await send(true, turn.message, turn.id);
  }
}

function openEditor(turn: AssistantTurn) {
  editTarget.value = turn;
  editedText.value = turn.message;
  editorOpen.value = true;
}

function resend() {
  if (!editTarget.value) return;
  editorOpen.value = false;
  clearPreview();
  void send(false, editedText.value, editTarget.value.id);
}

async function openPreview(item: ChatArtifact) {
  const focused = document.activeElement;
  if (focused instanceof HTMLElement && !artifactRegion.value?.contains(focused)) {
    previewOpener = focused;
  }
  artifact.value = item;
  await nextTick();
  artifactRegion.value?.focus();
}

function clearPreview() {
  artifact.value = undefined;
  previewOpener = undefined;
}

async function closePreview() {
  const opener = previewOpener;
  clearPreview();
  await nextTick();
  opener?.focus();
}

async function copyReply(turn: AssistantTurn) {
  if (turn.reply && (await copyToClipboard(assistantReportPlainText(turn.reply)))) {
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
  <div
    class="chat-workspace"
    :class="{ 'with-preview': artifact, 'history-collapsed': !historyVisible }"
  >
    <ChatHistory
      v-show="historyVisible"
      ref="historyPanel"
      v-model="search"
      class="chat-history"
      :class="{ 'is-open': historyOpen }"
      :inert="previewOnly"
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
      :inert="previewOnly"
      aria-labelledby="chat-title"
    >
      <header class="chat-header">
        <el-button
          ref="historyControl"
          class="history-control"
          :title="t(historyVisible ? 'assistantChat.hideHistory' : 'assistantChat.history')"
          text
          :aria-label="t(historyVisible ? 'assistantChat.hideHistory' : 'assistantChat.history')"
          :aria-expanded="historyVisible"
          aria-controls="chat-history"
          @click="toggleHistory"
        >
          <PanelLeftClose v-if="historyVisible" :size="18" />
          <PanelLeftOpen v-else :size="18" />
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
          :queries-disabled="!mcpEnabled"
          content-class="mx-auto w-full max-w-3xl gap-6 px-5 py-6 sm:px-6"
          full-page
          @decide="decide"
          @rerun="rerun"
          @copy="copyReply"
          @edit="openEditor"
          @retry="retry"
          @feedback="feedback"
          @preview="openPreview"
        >
          <template #empty>
            <div class="mx-auto flex max-w-xl flex-col items-center gap-3 py-8 text-center">
              <h2 class="text-2xl font-semibold leading-tight sm:text-3xl">
                {{ t("assistantChat.welcome") }}
              </h2>
              <p class="text-sm leading-relaxed text-muted-foreground">
                {{
                  t(
                    mcpEnabled
                      ? "assistantChat.welcomeDetail"
                      : "assistantChat.welcomeDetailWithoutMcp",
                  )
                }}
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
            <template #textarea>
              <ChatCommandTextarea
                ref="commandInput"
                :disabled="busy || loading || switching"
                :commands-enabled="commandsEnabled"
                :mentions-enabled="mcpEnabled"
                :services="services.data.value ?? []"
                @mention="serviceId = $event"
              />
            </template>
            <template #tools>
              <div class="agent-controls" @click.stop>
                <el-select
                  v-if="models.length"
                  v-model="modelId"
                  class="model-select"
                  filterable
                  clearable
                  size="small"
                  :disabled="busy || loading || switching"
                  :aria-label="t('assistantChat.model')"
                  :placeholder="effectiveModel?.name ?? t('assistantChat.defaultModel')"
                >
                  <template #prefix><Cpu :size="13" /></template>
                  <el-option
                    v-for="model in models"
                    :key="model.id"
                    :value="model.id"
                    :label="model.name"
                  >
                    <span class="mr-3">{{ model.name }}</span>
                    <span class="text-xs text-muted-foreground">{{ model.provider_name }}</span>
                  </el-option>
                </el-select>
                <el-select
                  v-if="efforts.length"
                  v-model="reasoningEffort"
                  class="effort-select"
                  size="small"
                  clearable
                  :disabled="busy || loading || switching"
                  :aria-label="t('assistantChat.reasoningEffort')"
                  :placeholder="
                    t(
                      effectiveModel?.default_reasoning_effort
                        ? `assistantChat.effort.${effectiveModel.default_reasoning_effort}`
                        : 'assistantChat.reasoningEffort',
                    )
                  "
                >
                  <template #prefix><BrainCircuit :size="13" /></template>
                  <el-option
                    v-for="effort in efforts"
                    :key="effort"
                    :value="effort"
                    :label="t(`assistantChat.effort.${effort}`)"
                  />
                </el-select>
                <el-select
                  v-if="mcpEnabled"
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
                  <template #prefix><AtSign :size="13" /></template>
                  <el-option
                    v-for="item in services.data.value"
                    :key="item.id"
                    :value="item.id"
                    :label="item.name"
                  />
                </el-select>
                <button
                  v-if="commandsEnabled"
                  type="button"
                  class="command-button"
                  :disabled="busy || loading || switching"
                  :aria-label="t('assistantChat.commandMenu')"
                  :title="t('assistantChat.commandMenu')"
                  @click="commandInput?.openCommands()"
                >
                  <Slash :size="13" />
                </button>
                <el-button
                  v-if="capabilities.isError.value || (mcpEnabled && services.isError.value)"
                  link
                  size="small"
                  type="primary"
                  @click="capabilities.isError.value ? capabilities.refetch() : services.refetch()"
                >
                  {{ t("common.refresh") }}
                </el-button>
              </div>
            </template>
          </ChatComposer>
        </div>
      </template>
    </section>
    <aside
      v-if="artifact"
      ref="artifactRegion"
      class="chat-preview"
      tabindex="-1"
      :aria-label="t('assistantChat.artifactPreview')"
      @keydown.esc.stop="closePreview"
    >
      <ChatArtifactPanel :artifact="artifact" @close="closePreview" />
    </aside>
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

.chat-workspace.history-collapsed {
  grid-template-columns: minmax(0, 1fr);
}

.history-control {
  display: inline-flex;
}

.chat-composer {
  width: 100%;
  max-width: 48rem;
  margin-inline: auto;
  padding: 0 1.25rem 1rem;
}

.chat-composer :deep([data-slot="input-group"]) {
  overflow: visible;
}

.agent-controls {
  display: flex;
  min-width: 0;
  flex: 1;
  flex-wrap: wrap;
  align-items: center;
  gap: 0.375rem;
}

.model-select,
.service-select {
  width: min(11rem, 39vw);
}

.effort-select {
  width: 7.5rem;
}

.command-button {
  display: grid;
  width: 1.75rem;
  height: 1.5rem;
  place-items: center;
  border: 1px solid var(--border);
  border-radius: var(--radius-md);
  color: var(--muted-foreground);
}

.command-button:not(:disabled):hover {
  background: var(--accent);
  color: var(--foreground);
}

.command-button:disabled {
  opacity: 0.55;
}

.chat-preview {
  min-width: 0;
  min-height: 0;
  padding: 0.75rem;
  border-left: 1px solid var(--border);
  background: var(--background);
}

@media (min-width: 1280px) {
  .chat-workspace.with-preview {
    grid-template-columns: 15rem minmax(0, 1fr) minmax(20rem, min(34vw, 38rem));
  }

  .chat-workspace.with-preview.history-collapsed {
    grid-template-columns: minmax(0, 1fr) minmax(20rem, min(34vw, 38rem));
  }
}

@media (max-width: 1279px) {
  .chat-preview {
    position: absolute;
    z-index: 2;
    inset: 0;
    border-left: 0;
  }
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
