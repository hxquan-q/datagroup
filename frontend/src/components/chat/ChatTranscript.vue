<script setup lang="ts">
import { computed, defineAsyncComponent, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import type {
  AssistantFeedback,
  AssistantProposal,
  AssistantResult,
  AssistantToolEvent,
  AssistantTurn,
} from "~/api/assistantChat";
import {
  Conversation,
  ConversationContent,
  ConversationEmptyState,
  ConversationScrollButton,
} from "~/components/ai-elements/conversation";
import { Loader } from "~/components/ai-elements/loader";
import { Message, MessageContent, MessageResponse } from "~/components/ai-elements/message";
import { useStreamingReveal } from "~/composables/useStreamingReveal";
import ChatProcess from "./ChatProcess.vue";
import ChatTurn from "./ChatTurn.vue";
import ChatViewport from "./ChatViewport.vue";
import type { ChatArtifact } from "./rich/chatArtifact";

const ChatRichResponse = defineAsyncComponent(() => import("./rich/ChatRichResponse.vue"));

interface Props {
  turns: AssistantTurn[];
  busy: boolean;
  loading: boolean;
  activeTool: string;
  draft: string;
  inFlight: string;
  notice: string;
  proposalBusy: Set<string>;
  conflicts: Set<string>;
  rerunning: Set<string>;
  rerunResults: Record<string, AssistantResult[]>;
  contentClass?: string;
  fullPage?: boolean;
  scrollId?: string;
  turnsLocked?: boolean;
  trace?: { reasoning: string; tools: AssistantToolEvent[] };
  feedbackPending?: Set<string>;
  queriesDisabled?: boolean;
}
const props = defineProps<Props>();
const emit = defineEmits<{
  decide: [proposal: AssistantProposal, action: "apply" | "reject"];
  rerun: [turnId: string, queryId: string];
  copy: [turn: AssistantTurn];
  edit: [turn: AssistantTurn];
  retry: [turn: AssistantTurn];
  feedback: [turn: AssistantTurn, rating: NonNullable<AssistantFeedback>];
  preview: [artifact: ChatArtifact];
}>();
const { t } = useI18n();
const empty = computed(() => !props.turns.length && !props.busy && !props.loading && !props.notice);
const displayedTurns = computed(() => (props.fullPage && props.loading ? [] : props.turns));
const ownViewport = computed(() => props.fullPage || Boolean(props.scrollId));
const viewport = computed(() => (ownViewport.value ? ChatViewport : Conversation));
const shownDraft = useStreamingReveal(() => props.draft);
// The live process block hands its manual state to the final block once the reply lands.
const liveProcessOpen = ref<boolean>();
watch(
  () => props.busy,
  (busy) => {
    if (busy) liveProcessOpen.value = undefined;
  },
);
</script>

<template>
  <component
    :is="viewport"
    v-loading="loading"
    class="min-h-0 flex-1"
    v-bind="
      ownViewport
        ? {
            busy,
            loading,
            empty,
            turns: displayedTurns,
            scrollId,
            hideNavigation: Boolean(scrollId),
            label: scrollId ? t('assistantChat.platformTitle') : undefined,
          }
        : { ariaLabel: t('assistantChat.platformTitle') }
    "
  >
    <ConversationContent :class="contentClass">
      <ConversationEmptyState v-if="empty" :class="fullPage && 'p-0'">
        <slot name="empty" />
      </ConversationEmptyState>
      <ChatTurn
        v-for="(turn, index) in displayedTurns"
        :key="turn.id"
        :data-chat-turn-id="fullPage ? turn.id : undefined"
        :turn="turn"
        :show-failure="!busy && !notice"
        :proposal-busy="proposalBusy"
        :conflicts="conflicts"
        :rerunning="rerunning"
        :rerun-results="rerunResults"
        :full-page="fullPage"
        :latest="!busy && index === displayedTurns.length - 1"
        :process-open="index === displayedTurns.length - 1 ? liveProcessOpen : undefined"
        :busy="busy || turnsLocked || turn.status === 'RUNNING'"
        :feedback-pending="!!turn.reply_id && feedbackPending?.has(turn.reply_id)"
        :queries-disabled="queriesDisabled"
        @decide="(proposal, action) => emit('decide', proposal, action)"
        @rerun="(turnId, queryId) => emit('rerun', turnId, queryId)"
        @copy="emit('copy', turn)"
        @edit="emit('edit', turn)"
        @retry="emit('retry', turn)"
        @feedback="emit('feedback', turn, $event)"
        @preview="emit('preview', $event)"
      >
        <template v-if="$slots.proposals" #proposals="scope">
          <slot name="proposals" v-bind="scope" />
        </template>
      </ChatTurn>
      <slot />
      <div v-if="inFlight || busy" :class="fullPage ? 'flex min-w-0 flex-col gap-5' : 'contents'">
        <Message v-if="inFlight" from="user">
          <MessageContent :class="fullPage ? 'whitespace-pre-wrap break-words' : undefined">
            {{ inFlight }}
          </MessageContent>
        </Message>
        <Message v-if="busy" from="assistant" :class="fullPage ? 'max-w-full' : undefined">
          <MessageContent :class="fullPage ? 'w-full min-w-0 gap-3' : undefined">
            <ChatProcess
              v-if="trace"
              :active="!draft || trace.tools.some((tool) => !tool.status)"
              :reasoning="trace.reasoning"
              :tools="trace.tools"
              @toggle="liveProcessOpen = $event"
            />
            <p v-else-if="activeTool" class="text-xs text-muted-foreground" role="status">
              {{ t("assistantChat.callingTool", { tool: activeTool }) }}
            </p>
            <ChatRichResponse
              v-if="draft && fullPage"
              id="draft"
              :text="shownDraft"
              :enable-artifacts="false"
              streaming
            />
            <MessageResponse v-else-if="draft" :content="shownDraft" />
            <div
              v-else-if="fullPage"
              class="w-full max-w-[42rem] space-y-2.5 py-1 motion-safe:animate-pulse"
              aria-hidden="true"
            >
              <div class="h-3.5 w-[72%] rounded-full bg-muted" />
              <div class="h-3.5 w-[96%] rounded-full bg-muted" />
              <div class="h-3.5 w-[64%] rounded-full bg-muted" />
            </div>
            <Loader v-else-if="!trace" :size="16" :aria-label="t('assistantChat.thinking')" />
          </MessageContent>
        </Message>
      </div>
      <p v-if="notice" class="text-xs text-muted-foreground" role="status">
        {{ t(`assistantChat.${notice}`) }}
      </p>
      <slot name="after" />
    </ConversationContent>
    <ConversationScrollButton v-if="!ownViewport" :aria-label="t('assistantChat.scrollToLatest')" />
  </component>
</template>
