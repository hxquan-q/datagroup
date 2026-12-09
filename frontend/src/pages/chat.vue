<script setup lang="ts">
import ConversationPane from "~/components/layouts/ConversationPane.vue";
import { computed, defineAsyncComponent, nextTick, ref, shallowRef, watch } from "vue";
import { useQuery, useQueryClient } from "@tanstack/vue-query";
import { refDebounced, until, useLocalStorage, useMediaQuery } from "@vueuse/core";
import { PanelLeftClose, PanelLeftOpen, Plus, Slash, CornerDownLeft } from "@lucide/vue";
import { toast } from "vue-sonner";
import { confirm } from "~/composables/confirm";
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
import { Button } from "~/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "~/components/ui/dialog";
import { Textarea } from "~/components/ui/textarea";
import { Empty, EmptyContent, EmptyTitle } from "~/components/ui/empty";
import ChatRequestOptions from "~/components/chat/ChatRequestOptions.vue";
import ChatCommandTextarea from "~/components/chat/ChatCommandTextarea.vue";
import ChatComposer from "~/components/chat/ChatComposer.vue";
import ChatHistory from "~/components/chat/ChatHistory.vue";
import ChatTranscript from "~/components/chat/ChatTranscript.vue";
import ConversationWorkspaceShell from "~/components/layouts/ConversationWorkspaceShell.vue";
import type { ChatArtifact } from "~/components/chat/rich/chatArtifact";
import { useRunningConversation } from "~/composables/useRunningConversation";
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
const historyRetry = shallowRef<{ term: string }>();
const historyRetrying = computed(() => historyRetry.value?.term === keyword.value);
const historyVisible = computed(() =>
  compactHistory.value ? historyOpen.value : !historyCollapsed.value,
);
const historyPanel = ref<InstanceType<typeof ChatHistory>>();
const commandInput = ref<InstanceType<typeof ChatCommandTextarea>>();
const loadFailed = ref(false);
const loadAttempt = ref(0);
const serviceId = ref<string>();
const requestedService = computed(() =>
  !requestedId.value && typeof route.query.service === "string" ? route.query.service : undefined,
);
const activeServiceId = computed({
  get: () => requestedService.value || serviceId.value,
  set: (id: string | undefined) => {
    serviceId.value = id;
    if (requestedService.value && requestedService.value !== id) void navigate(undefined, true);
  },
});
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
const prompts = computed(
  () =>
    [
      "suggestion1",
      activeServiceId.value ? "serviceSuggestion" : "suggestion2",
      "suggestion3",
    ] as const,
);

const history = useQuery({
  queryKey: computed(() => assistantChatKeys.history(auth.user?.id, keyword.value)),
  queryFn: ({ signal }) => listAssistantConversations(keyword.value || undefined, signal),
  enabled: computed(() => !!auth.user),
  meta: { inlineError: true },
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
      const response = await listMcpServices(page, 100, undefined, "PUBLISHED", signal);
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
    mcpEnabled.value && activeServiceId.value
      ? { mcp_service_id: activeServiceId.value }
      : undefined,
  modelOptions: () => ({ model_id: modelId.value, reasoning_effort: reasoningEffort.value }),
  historyChanged: () => {
    void queryClient.invalidateQueries({ queryKey: assistantChatKeys.histories(auth.user?.id) });
  },
  conversationCreated: (id) => {
    if (router.currentRoute.value.path === "/chat" && !requestedId.value) {
      serviceId.value = activeServiceId.value;
      void navigate(id, true);
    }
  },
  conversationDeleted: () => {
    serviceId.value = undefined;
    clearPreview();
    void navigate(undefined, true);
  },
});
const switching = computed(() => requestedId.value !== current.value && !busy.value);
const runningConversation = computed(() =>
  !busy.value && !loading.value && !switching.value && turns.value.at(-1)?.status === "RUNNING"
    ? current.value
    : undefined,
);
const { failed: followFailed, retry: retryFollow } = useRunningConversation(
  runningConversation,
  (detail) => {
    // Historical GETs carry query references; keep in-memory rows only for the same immutable reply.
    const priorResults = new Map(
      turns.value
        .filter((turn) => turn.reply_id)
        .map((turn) => [turn.reply_id, turn.artifacts.results]),
    );
    turns.value = detail.turns.map((turn) => {
      const saved = turn.reply_id ? priorResults.get(turn.reply_id) : undefined;
      return !turn.artifacts.results.length && saved?.length
        ? { ...turn, artifacts: { ...turn.artifacts, results: saved } }
        : turn;
    });
    currentTitle.value = detail.conversation.title;
    if (notice.value === "busyElsewhere") notice.value = "";
    void queryClient.invalidateQueries({ queryKey: assistantChatKeys.histories(auth.user?.id) });
  },
);
const unavailable = computed(() => switching.value && loadFailed.value);
const welcome = computed(
  () =>
    !loading.value &&
    !switching.value &&
    !visibleTurns.value.length &&
    !busy.value &&
    !notice.value,
);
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

const linkAttempt = ref(0);
const checkingService = ref(false);
const verifiedService = ref<string>();
watch(
  [requestedService, linkAttempt, () => auth.user?.id],
  async ([id, , user], _, onCleanup) => {
    verifiedService.value = undefined;
    checkingService.value = !!id;
    if (!id || !user) return;
    let active = true;
    onCleanup(() => {
      active = false;
    });
    const capability = await capabilities.refetch({ cancelRefetch: false });
    if (!active) return;
    if (capability.isSuccess && capability.data.mcp_enabled) {
      const catalog = await services.refetch({ cancelRefetch: false });
      if (!active) return;
      if (catalog.isSuccess && catalog.data.some((item) => item.id === id))
        verifiedService.value = id;
    }
    checkingService.value = false;
  },
  { immediate: true },
);
const serviceBlocked = computed(
  () =>
    !!requestedService.value &&
    (verifiedService.value !== requestedService.value ||
      !mcpEnabled.value ||
      !services.data.value?.some((item) => item.id === requestedService.value)),
);

function continueWithoutService() {
  activeServiceId.value = undefined;
}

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
    if (requestedService.value) void navigate();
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

async function reloadHistory(event: MouseEvent) {
  const button = event.currentTarget;
  const keyboard = event.detail === 0;
  const term = search.value.trim();
  const path = route.fullPath;
  if (historyRetrying.value || term !== keyword.value) return;
  const request = { term };
  historyRetry.value = request;

  const { isSuccess } = await history.refetch();
  if (historyRetry.value !== request) return;
  const sameView = () =>
    historyVisible.value && route.fullPath === path && search.value.trim() === term;
  const restoreFocus = isSuccess && keyboard && sameView() && document.activeElement === button;
  historyRetry.value = undefined;
  if (!restoreFocus) return;
  await nextTick();
  if (sameView() && document.activeElement === document.body) historyPanel.value?.focusSearch();
}

function laterTurns(turn: AssistantTurn) {
  const index = turns.value.findIndex(({ id }) => id === turn.id);
  return index < 0 ? 0 : turns.value.length - index - 1;
}

async function retry(turn: AssistantTurn) {
  const id = current.value;
  const count = laterTurns(turn);
  if (count) {
    if (
      !(await confirm({
        title: t("assistantChat.replaceTitle"),
        description: t("assistantChat.replaceWarning", { count }),
        confirmText: t("assistantChat.replaceConfirm"),
        cancelText: t("common.cancel"),
        tone: "danger",
      }))
    )
      return;
  }
  if (current.value === id && !runningConversation.value) {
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
  if (!editTarget.value || runningConversation.value) return;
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
    toast.success(t("assistantChat.copiedReply"));
  } else toast.error(t("assistantChat.copyFailed"));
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
  <ConversationWorkspaceShell :history-visible="historyVisible" :preview-open="!!artifact">
    <template #history>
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
        :retrying="historyRetrying"
        @create="startNew"
        @select="selectConversation"
        @manage="editConversation"
        @reload="reloadHistory"
        @close="closeHistory"
        @keydown.esc.stop="closeHistory"
      />
    </template>
    <ConversationPane
      class="chat-main"
      :class="{ 'history-open': historyOpen }"
      :inert="previewOnly"
      aria-labelledby="chat-title"
    >
      <template #toolbar>
        <Button
          ref="historyControl"
          type="button"
          variant="ghost"
          size="icon"
          class="shrink-0"
          :title="t(historyVisible ? 'assistantChat.hideHistory' : 'assistantChat.history')"
          :aria-label="t(historyVisible ? 'assistantChat.hideHistory' : 'assistantChat.history')"
          :aria-expanded="historyVisible"
          aria-controls="chat-history"
          @click="toggleHistory"
        >
          <PanelLeftClose v-if="historyVisible" aria-hidden="true" /><PanelLeftOpen
            v-else
            aria-hidden="true"
          />
        </Button>
        <h1
          id="chat-title"
          class="min-w-0 flex-1 truncate text-sm font-semibold"
          :title="switching ? undefined : title"
        >
          {{ switching ? t("assistantChat.title") : title }}
        </h1>
        <Button
          v-if="!historyVisible && !welcome"
          type="button"
          size="sm"
          variant="outline"
          :disabled="busy || loading"
          @click="startNew"
        >
          <Plus aria-hidden="true" />{{ t("assistantChat.newChat") }}
        </Button>
      </template>

      <Empty v-if="unavailable" role="status">
        <EmptyTitle>{{ t("assistantChat.unavailable") }}</EmptyTitle>
        <EmptyContent class="flex-row justify-center">
          <Button variant="outline" @click="loadAttempt++">{{ t("common.refresh") }}</Button>
          <Button @click="startNew">{{ t("assistantChat.newChat") }}</Button>
        </EmptyContent>
      </Empty>
      <Empty v-else-if="serviceBlocked" role="status">
        <EmptyTitle>{{
          t(
            checkingService
              ? "assistantChat.checkingService"
              : "assistantChat.requestedServiceUnavailable",
          )
        }}</EmptyTitle>
        <EmptyContent class="flex-row flex-wrap justify-center">
          <Button v-if="!checkingService" variant="outline" @click="linkAttempt++">{{
            t("common.refresh")
          }}</Button>
          <Button variant="link" @click="continueWithoutService">{{
            t("assistantChat.continueWithoutService")
          }}</Button>
        </EmptyContent>
      </Empty>
      <template v-else>
        <ChatTranscript
          v-if="!welcome"
          :key="transcriptRevision"
          :turns="visibleTurns"
          :busy="busy"
          :loading="loading || switching"
          active-tool=""
          :trace="trace"
          :draft="draft"
          :in-flight="inFlight"
          :notice="runningConversation ? 'busyElsewhere' : notice"
          :turns-locked="!!runningConversation"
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
        />
        <div class="composer-region" :class="{ 'is-welcome': welcome }">
          <div class="chat-composer">
            <div
              v-if="runningConversation && followFailed"
              role="status"
              class="flex items-center gap-2 text-xs"
            >
              {{ t("common.loadFailed") }}
              <Button type="button" size="sm" variant="link" @click="retryFollow">{{
                t("common.refresh")
              }}</Button>
            </div>
            <div v-if="welcome" class="mb-5 space-y-2">
              <h2 class="text-[length:var(--font-size-page)] leading-tight font-semibold">
                {{ t("assistantChat.welcome") }}
              </h2>
              <p class="text-sm leading-relaxed text-muted-foreground">
                {{
                  t(
                    mcpEnabled && services.data.value?.length
                      ? "assistantChat.welcomeDetail"
                      : "assistantChat.welcomeDetailWithoutMcp",
                  )
                }}
              </p>
            </div>
            <ChatComposer
              :key="composerRevision"
              :busy="busy"
              :loading="loading || switching || !!runningConversation"
              :input="input"
              @send="!runningConversation && send(false, $event)"
              @stop="stop"
            >
              <template #textarea>
                <ChatCommandTextarea
                  ref="commandInput"
                  :disabled="busy || loading || switching"
                  :commands-enabled="commandsEnabled"
                  :mentions-enabled="mcpEnabled"
                  :services="services.data.value ?? []"
                  @mention="activeServiceId = $event"
                />
              </template>
              <template #tools>
                <div class="flex min-w-0 flex-1 items-center gap-1" @click.stop>
                  <ChatRequestOptions
                    v-model:model-id="modelId"
                    v-model:reasoning-effort="reasoningEffort"
                    v-model:service-id="activeServiceId"
                    :models="models"
                    :effective-model="effectiveModel"
                    :mcp-enabled="mcpEnabled"
                    :services="services.data.value ?? []"
                    :loading-services="services.isPending.value"
                    :failed-services="services.isError.value"
                    :failed-capabilities="capabilities.isError.value"
                    :disabled="busy || loading || switching"
                    @reload="
                      capabilities.isError.value ? capabilities.refetch() : services.refetch()
                    "
                  />
                  <Button
                    v-if="commandsEnabled"
                    type="button"
                    variant="ghost"
                    size="icon"
                    :disabled="busy || loading || switching"
                    :aria-label="t('assistantChat.commandMenu')"
                    :title="t('assistantChat.commandMenu')"
                    @click="commandInput?.openCommands()"
                    ><Slash aria-hidden="true"
                  /></Button>
                </div>
              </template>
            </ChatComposer>
            <section v-if="welcome" class="mt-5" aria-labelledby="starter-heading">
              <h3 id="starter-heading" class="mb-2 text-xs font-semibold text-muted-foreground">
                {{ t("assistantChat.tryQuestion") }}
              </h3>
              <div class="flex flex-wrap gap-2">
                <Button
                  v-for="prompt in prompts"
                  :key="prompt"
                  type="button"
                  variant="outline"
                  size="sm"
                  class="h-auto min-h-10 max-w-full justify-start whitespace-normal py-1.5 text-left sm:min-h-8"
                  @click="commandInput?.insertPrompt(t(`assistantChat.${prompt}`))"
                  >{{ t(`assistantChat.${prompt}`)
                  }}<CornerDownLeft aria-hidden="true" class="text-muted-foreground"
                /></Button>
              </div>
            </section>
          </div>
        </div>
      </template>
    </ConversationPane>
    <template #preview>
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
    </template>
    <template #overlays>
      <Dialog v-model:open="editorOpen">
        <DialogContent class="w-[min(36rem,92vw)]">
          <DialogHeader
            ><DialogTitle>{{ t("assistantChat.editTurn") }}</DialogTitle>
            <DialogDescription v-if="replacedCount">{{
              t("assistantChat.replaceWarning", { count: replacedCount })
            }}</DialogDescription>
            <DialogDescription v-else class="sr-only">{{
              t("assistantChat.resend")
            }}</DialogDescription>
          </DialogHeader>
          <Textarea
            v-model="editedText"
            :aria-label="t('assistantChat.message')"
            :rows="5"
            maxlength="8000"
          />
          <DialogFooter>
            <Button type="button" variant="outline" @click="editorOpen = false">{{
              t("common.cancel")
            }}</Button>
            <Button
              type="button"
              :disabled="busy || !editedText.trim() || editedText.trim() === editTarget?.message"
              @click="resend"
            >
              {{ t(replacedCount ? "assistantChat.replaceConfirm" : "assistantChat.resend") }}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>
    </template>
  </ConversationWorkspaceShell>
</template>

<style scoped>
.chat-history {
  border-right: 1px solid var(--border);
}

.composer-region {
  flex: none;
  min-width: 0;
}
.composer-region.is-welcome {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  overflow-y: auto;
}
.chat-composer {
  width: 100%;
  max-width: 48rem;
  margin-inline: auto;
  padding: 0 clamp(1rem, 3vw, 1.5rem) max(1rem, env(safe-area-inset-bottom));
}
.is-welcome .chat-composer {
  margin-block: auto;
  padding-block: 2rem;
}
.chat-composer :deep([data-slot="input-group"]) {
  overflow: visible;
  border-radius: var(--radius-panel);
  background: var(--surface-default);
}

.chat-preview {
  min-width: 0;
  min-height: 0;
  padding: 0.75rem;
  border-left: 1px solid var(--border);
  background: var(--background);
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
  .chat-history:not(.is-open),
  .chat-main.history-open {
    display: none;
  }
}
</style>
