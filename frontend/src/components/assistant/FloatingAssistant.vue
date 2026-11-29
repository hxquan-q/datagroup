<script setup lang="ts">
import { computed, nextTick, onUnmounted, ref, watch } from "vue";
import { RouterLink, useRoute } from "vue-router";
import { useI18n } from "vue-i18n";
import { ElMessageBox } from "element-plus";
import { History, Link, MessageCircleMore, Pencil, Plus, RotateCcw, Send, Sparkles, Square, Trash2, X } from "@lucide/vue";
import {
  cancelAssistantTurn, createAssistantConversation, decideAssistantProposal, deleteAssistantConversation,
  listAssistantConversations, readAssistantConversation, renameAssistantConversation, streamAssistantTurn,
  rerunAssistantQuery, type AssistantConversation, type AssistantProposal, type AssistantResult, type AssistantTurn,
} from "~/api/assistantChat";
import { normalizeError, notifyError } from "~/api/http";
import AssistantQueryResult from "./AssistantQueryResult.vue";
import { assistantPage, assistantSourcePath } from "./assistantRoute";

const { t } = useI18n();
const route = useRoute();
const page = computed(() => assistantPage(route.path, route.params));
const prompts = computed(() => page.value.kind === "general"
  ? ["suggestion1", "suggestion2", "suggestion3"]
  : [`prompts.${page.value.kind}.first`, `prompts.${page.value.kind}.second`]);
const open = ref(false);
const showHistory = ref(false);
const conversations = ref<AssistantConversation[]>([]);
const current = ref<string>();
const turns = ref<AssistantTurn[]>([]);
const input = ref("");
const draft = ref("");
const inFlight = ref("");
const busy = ref(false);
const loading = ref(false);
const historyFailed = ref(false);
const notice = ref("");
const listRef = ref<HTMLElement>();
const proposalBusy = ref(new Set<string>());
const conflicts = ref(new Set<string>());
const rerunning = ref(new Set<string>());
const rerunResults = ref<Record<string, AssistantResult[]>>({});
let active: AbortController | undefined;
let canceling: Promise<void> | undefined;
let stopped = false;
const title = computed(() => conversations.value.find(item => item.id === current.value)?.title || t("assistantChat.untitled"));

async function loadHistory() {
  try {
    conversations.value = await listAssistantConversations();
    historyFailed.value = false;
  } catch (error) {
    historyFailed.value = true;
    notifyError(error, t("common.loadFailed"));
  }
}

watch(open, value => { if (value) void loadHistory(); });
watch([turns, draft, inFlight, open], async () => {
  await nextTick();
  listRef.value?.scrollTo({ top: listRef.value.scrollHeight });
});
onUnmounted(() => active?.abort());

async function resume(id: string) {
  if (busy.value || loading.value) return;
  loading.value = true;
  try {
    turns.value = (await readAssistantConversation(id)).turns;
    rerunResults.value = {};
    current.value = id;
    notice.value = "";
    input.value = "";
    showHistory.value = false;
  } catch (error) {
    notifyError(error, t("common.loadFailed"));
  } finally {
    loading.value = false;
  }
}

function newChat() {
  current.value = undefined;
  turns.value = [];
  rerunResults.value = {};
  input.value = "";
  notice.value = "";
  showHistory.value = false;
}

async function editConversation(item: AssistantConversation, remove: boolean) {
  if (busy.value || loading.value) return;
  try {
    if (remove) {
      await ElMessageBox.confirm(t("assistantChat.deleteWarning"), t("assistantChat.delete"), { type: "warning" });
      await deleteAssistantConversation(item.id);
      if (current.value === item.id) newChat();
    } else {
      const { value } = await ElMessageBox.prompt(t("assistantChat.titleLabel"), t("assistantChat.rename"), {
        inputValue: item.title || "", inputPattern: /^\s*\S.{0,119}$/s, inputErrorMessage: t("assistantChat.titleInvalid"),
      });
      await renameAssistantConversation(item.id, value.trim());
    }
    await loadHistory();
  } catch (error) {
    if (error !== "cancel" && error !== "close") notifyError(error, t("common.operationFailed"));
  }
}

async function send(retry = false, prompt = input.value) {
  const message = prompt.trim();
  if (busy.value || loading.value || (!retry && !message) || (retry && !current.value)) return;
  const context = page.value.context;
  const controller = new AbortController();
  busy.value = true;
  active = controller;
  stopped = false;
  notice.value = "";
  if (!retry) {
    input.value = "";
    inFlight.value = message;
  }
  let id = current.value;
  try {
    if (!id) {
      const created = await createAssistantConversation();
      id = current.value = created.id;
      conversations.value = [created, ...conversations.value];
    }
    if (controller.signal.aborted) throw new Error();
    const result = await streamAssistantTurn(retry ? { conversation_id: id, retry: true }
      : { conversation_id: id, message, context }, controller, delta => { draft.value += delta; });
    turns.value = [...turns.value.filter(turn => turn.id !== result.turn.id), result.turn];
    if (!result.llm_configured) notice.value = "notConfigured";
  } catch {
    await canceling;
    notice.value = stopped ? "stopped" : "turnFailed";
    if (id) {
      try {
        const detail = await readAssistantConversation(id);
        turns.value = detail.turns.map(turn => {
          const previous = turns.value.find(item => item.id === turn.id);
          if (previous && turn.artifacts.queries[0]?.id === previous.artifacts.queries[0]?.id) {
            turn.artifacts.results = previous.artifacts.results;
          }
          return turn;
        });
        if (!retry && !detail.turns.some(turn => turn.message === message)) input.value = message;
      } catch {
        if (!retry) input.value = message;
      }
    } else if (!retry) input.value = message;
  } finally {
    active = undefined;
    canceling = undefined;
    busy.value = false;
    draft.value = "";
    inFlight.value = "";
    void loadHistory();
  }
}

function stop() {
  if (!active || active.signal.aborted) return;
  stopped = true;
  if (current.value) canceling = cancelAssistantTurn(current.value).catch(error => {
    notifyError(error, t("common.operationFailed"));
  });
  active.abort();
}

async function decide(proposal: AssistantProposal, action: "apply" | "reject") {
  proposalBusy.value.add(proposal.id);
  try {
    const saved = await decideAssistantProposal(proposal.id, action);
    Object.assign(proposal, saved);
    conflicts.value.delete(proposal.id);
  } catch (error) {
    if (normalizeError(error).status === 409) conflicts.value.add(proposal.id);
    else notifyError(error, t("common.operationFailed"));
  } finally {
    proposalBusy.value.delete(proposal.id);
  }
}

async function rerun(turnId: string, queryId: string) {
  const id = current.value;
  if (!id) return;
  rerunning.value.add(queryId);
  try {
    const results = await rerunAssistantQuery(id, turnId, queryId);
    if (current.value === id) rerunResults.value[queryId] = results;
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    rerunning.value.delete(queryId);
  }
}

function enter(event: Event) {
  if (event instanceof KeyboardEvent && event.isComposing) return;
  event.preventDefault();
  void send();
}
</script>

<template>
  <div class="assistant-dock">
    <section v-if="open" class="assistant-panel" role="dialog" :aria-label="t('assistantChat.title')" @keydown.esc.stop="open = false">
      <header class="assistant-header">
        <Sparkles :size="18" class="assistant-accent" />
        <div class="assistant-heading">
          <strong>{{ t("assistantChat.title") }}</strong>
          <small :title="title">{{ title }}</small>
        </div>
        <el-button link :disabled="busy || loading" :title="t('assistantChat.newChat')" :aria-label="t('assistantChat.newChat')" @click="newChat"><Plus :size="19" /></el-button>
        <el-button link :title="t('assistantChat.history')" :aria-label="t('assistantChat.history')" :aria-expanded="showHistory" @click="showHistory = !showHistory"><History :size="18" /></el-button>
        <el-button link :title="t('assistantChat.close')" :aria-label="t('assistantChat.close')" @click="open = false"><X :size="18" /></el-button>
      </header>

      <div v-if="showHistory" class="assistant-history">
        <strong>{{ t("assistantChat.history") }}</strong>
        <el-button v-if="historyFailed" link type="primary" @click="loadHistory">{{ t("common.refresh") }}</el-button>
        <p v-else-if="!conversations.length">{{ t("assistantChat.noHistory") }}</p>
        <div v-for="item in conversations" :key="item.id" class="history-item">
          <button class="history-title cursor-pointer" :disabled="busy || loading" :aria-current="item.id === current ? 'true' : undefined" :title="item.title || t('assistantChat.untitled')" @click="resume(item.id)">
            {{ item.title || t("assistantChat.untitled") }}
          </button>
          <el-button link :disabled="busy || loading" :title="t('assistantChat.rename')" :aria-label="t('assistantChat.rename')" @click="editConversation(item, false)"><Pencil :size="14" /></el-button>
          <el-button link type="danger" :disabled="busy || loading" :title="t('assistantChat.delete')" :aria-label="t('assistantChat.delete')" @click="editConversation(item, true)"><Trash2 :size="14" /></el-button>
        </div>
      </div>

      <div ref="listRef" v-loading="loading" class="assistant-feed">
        <div v-if="!turns.length && !busy" class="assistant-welcome">
          <Sparkles :size="26" class="assistant-accent" />
          <h2>{{ t("assistantChat.welcome") }}</h2>
          <p>{{ t("assistantChat.empty") }}</p>
        </div>
        <article v-for="turn in turns" :key="turn.id" class="assistant-turn">
          <p class="user-message">{{ turn.message }}</p>
          <p v-if="turn.reply" class="assistant-message">{{ turn.reply }}</p>
          <p v-if="turn.status === 'FAILED' && !busy && !notice" class="assistant-note">{{ t("assistantChat.turnFailed") }}</p>
          <div v-if="turn.artifacts.sources.length" class="assistant-sources" :aria-label="t('assistantChat.sources')">
            <RouterLink v-for="source in turn.artifacts.sources" :key="`${source.kind}:${source.id}`" :to="assistantSourcePath(source)" :title="source.label" class="assistant-chip">
              <Link :size="13" /><span>{{ source.label }}</span>
            </RouterLink>
          </div>
          <AssistantQueryResult v-for="(result, i) in turn.artifacts.results" :key="i" :result="result" />
          <div v-for="query in turn.artifacts.queries" :key="query.id">
            <el-button link type="primary" :loading="rerunning.has(query.id)" @click="rerun(turn.id, query.id)">
              {{ t("assistantChat.rerunQuery") }}
            </el-button>
            <AssistantQueryResult v-for="(result, i) in rerunResults[query.id]" :key="i" :result="result" />
            <p v-if="rerunResults[query.id]?.length === 0" class="assistant-note">{{ t("assistantChat.emptyResult") }}</p>
          </div>
          <section v-for="proposal in turn.proposals" :key="proposal.id" class="assistant-proposal">
            <strong>{{ proposal.change.target_name }} · {{ proposal.change.field }}</strong>
            <dl>
              <dt>{{ t("assistant.current") }}</dt><dd>{{ proposal.change.current_value || "—" }}</dd>
              <dt>{{ t("assistant.suggested") }}</dt><dd>{{ proposal.change.proposed_value }}</dd>
            </dl>
            <p v-if="proposal.change.reason" class="assistant-note">{{ proposal.change.reason }}</p>
            <p v-if="conflicts.has(proposal.id)" class="assistant-conflict" role="alert">{{ t("assistantChat.conflict") }}</p>
            <div v-if="proposal.status === 'PENDING'">
              <el-button size="small" type="primary" :disabled="proposalBusy.has(proposal.id) || conflicts.has(proposal.id)" @click="decide(proposal, 'apply')">{{ t("assistantChat.confirm") }}</el-button>
              <el-button size="small" :disabled="proposalBusy.has(proposal.id)" @click="decide(proposal, 'reject')">{{ t("assistantChat.reject") }}</el-button>
            </div>
            <el-tag v-else size="small" :type="proposal.status === 'APPLIED' ? 'success' : 'info'">{{ t(`assistantChat.status.${proposal.status}`) }}</el-tag>
          </section>
        </article>
        <p v-if="inFlight" class="user-message">{{ inFlight }}</p>
        <p v-if="busy" class="assistant-message">{{ draft || t("assistantChat.thinking") }}</p>
        <p v-if="notice" class="assistant-note" role="status">{{ t(`assistantChat.${notice}`) }}</p>
        <el-button v-if="turns.length && !busy" link type="primary" class="self-start" :disabled="loading || turns[turns.length - 1]?.status === 'RUNNING'" @click="send(true)">
          <RotateCcw :size="14" class="mr-1" />{{ t("assistantChat.retry") }}
        </el-button>
      </div>

      <footer class="assistant-footer">
        <div v-if="!busy" class="assistant-prompts">
          <button v-for="prompt in prompts" :key="prompt" class="assistant-chip cursor-pointer" :disabled="loading" @click="send(false, t(`assistantChat.${prompt}`))">{{ t(`assistantChat.${prompt}`) }}</button>
        </div>
        <div class="assistant-compose">
          <el-input v-model="input" type="textarea" :rows="2" maxlength="8000" resize="none"
            :placeholder="t('assistantChat.placeholder')" :aria-label="t('assistantChat.message')" @keydown.enter.exact="enter" />
          <el-button v-if="busy" :title="t('assistantChat.stop')" :aria-label="t('assistantChat.stop')" @click="stop"><Square :size="16" /></el-button>
          <el-button v-else type="primary" :disabled="!input.trim() || loading" :title="t('assistantChat.send')" :aria-label="t('assistantChat.send')" @click="send()"><Send :size="16" /></el-button>
        </div>
      </footer>
    </section>
    <el-button circle type="primary" class="assistant-launch" :aria-expanded="open" :aria-label="t('assistantChat.title')" @click="open = !open">
      <MessageCircleMore :size="23" />
    </el-button>
  </div>
</template>

<style scoped>
.assistant-dock { position: fixed; inset: auto 24px 24px auto; z-index: 2000; display: grid; justify-items: end; gap: 12px; }
.assistant-launch { width: 52px; height: 52px; box-shadow: var(--ep-box-shadow-light); }
.assistant-panel { display: flex; flex-direction: column; width: min(480px, calc(100vw - 48px)); height: min(680px, calc(100dvh - 108px)); overflow: hidden; border: 1px solid var(--ep-border-color); border-radius: 16px; background: var(--ep-bg-color); box-shadow: var(--ep-box-shadow); color: var(--ep-text-color-primary); }
.assistant-header, .assistant-compose { display: flex; align-items: center; gap: 8px; }
.assistant-header { padding: 12px 16px; border-bottom: 1px solid var(--ep-border-color-lighter); }
.assistant-header .el-button + .el-button, .history-item .el-button + .el-button { margin-left: 0; }
.assistant-heading { flex: 1; min-width: 0; display: grid; font-size: 16px; }
.assistant-heading small, .history-title { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.assistant-heading small, .assistant-note, .assistant-history > p, .assistant-welcome > p { color: var(--ep-text-color-secondary); font-size: 12px; }
.assistant-accent { color: var(--ep-color-primary); }
.assistant-history { padding: 12px 16px; overflow: auto; max-height: 30%; border-bottom: 1px solid var(--ep-border-color-lighter); font-size: 13px; }
.history-item { display: flex; gap: 8px; align-items: center; padding-block: 4px; }
.history-title { flex: 1; text-align: left; padding: 4px 8px; border-radius: 4px; }
.history-title:is(:hover, [aria-current="true"]) { background: var(--ep-fill-color-light); color: var(--ep-color-primary); }
.assistant-feed { flex: 1; min-height: 0; overflow: auto; display: flex; flex-direction: column; gap: 12px; padding: 16px; }
.assistant-welcome { display: grid; gap: 8px; margin: auto 0; padding: 16px; }
.assistant-welcome h2 { font-size: 20px; font-weight: 700; }
.assistant-turn { display: grid; gap: 8px; min-width: 0; }
.user-message, .assistant-message { font-size: 14px; line-height: 1.55; white-space: pre-wrap; overflow-wrap: anywhere; }
.user-message { max-width: 86%; justify-self: end; align-self: end; padding: 8px 12px; background: var(--ep-color-primary-light-9); color: var(--ep-text-color-primary); border-radius: 12px; }
.assistant-message { padding: 4px 0; }
.assistant-sources, .assistant-prompts { display: flex; flex-wrap: wrap; gap: 4px; }
.assistant-chip { display: inline-flex; gap: 4px; align-items: center; max-width: 100%; padding: 4px 8px; border: 1px solid var(--ep-border-color-light); border-radius: 12px; color: var(--ep-text-color-regular); font-size: 12px; text-align: left; }
.assistant-chip span { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.assistant-chip:hover { border-color: var(--ep-color-primary); color: var(--ep-color-primary); }
.assistant-chip:focus-visible, .history-title:focus-visible { outline: 2px solid var(--ep-color-primary); outline-offset: 2px; }
.assistant-proposal { display: grid; gap: 8px; padding: 12px; border: 1px solid var(--ep-border-color-light); border-radius: 8px; background: var(--ep-fill-color-lighter); font-size: 13px; overflow-wrap: anywhere; }
.assistant-proposal dl { display: grid; grid-template-columns: max-content 1fr; gap: 4px 8px; }
.assistant-proposal dt { color: var(--ep-text-color-secondary); }
.assistant-conflict { color: var(--ep-color-warning); }
.assistant-footer { display: grid; gap: 8px; border-top: 1px solid var(--ep-border-color-lighter); padding: 12px 16px; }
@media (max-width: 480px) {
  .assistant-dock { inset: auto 12px 12px auto; }
  .assistant-panel { width: calc(100vw - 24px); height: min(680px, calc(100dvh - 84px)); }
}
</style>
