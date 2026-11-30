<script setup lang="ts">
import { computed, defineAsyncComponent } from "vue";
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
const viewport = computed(() => (props.fullPage ? ChatViewport : Conversation));
</script>

<template>
  <component
    :is="viewport"
    v-loading="loading"
    class="min-h-0 flex-1"
    v-bind="
      fullPage
        ? { busy, loading, empty, turns: displayedTurns }
        : { ariaLabel: t('assistantChat.title') }
    "
  >
    <ConversationContent :class="contentClass">
      <ConversationEmptyState v-if="empty" :class="fullPage && 'p-0'">
        <slot name="empty" />
      </ConversationEmptyState>
      <ChatTurn
        v-for="turn in displayedTurns"
        :key="turn.id"
        :data-chat-turn-id="fullPage ? turn.id : undefined"
        :turn="turn"
        :show-failure="!busy && !notice"
        :proposal-busy="proposalBusy"
        :conflicts="conflicts"
        :rerunning="rerunning"
        :rerun-results="rerunResults"
        :full-page="fullPage"
        :busy="busy || turn.status === 'RUNNING'"
        :feedback-pending="!!turn.reply_id && feedbackPending?.has(turn.reply_id)"
        :queries-disabled="queriesDisabled"
        @decide="(proposal, action) => emit('decide', proposal, action)"
        @rerun="(turnId, queryId) => emit('rerun', turnId, queryId)"
        @copy="emit('copy', turn)"
        @edit="emit('edit', turn)"
        @retry="emit('retry', turn)"
        @feedback="emit('feedback', turn, $event)"
        @preview="emit('preview', $event)"
      />
      <slot />
      <Message v-if="inFlight" from="user">
        <MessageContent :class="fullPage ? 'whitespace-pre-wrap break-words' : undefined">
          {{ inFlight }}
        </MessageContent>
      </Message>
      <Message v-if="busy" from="assistant" :class="fullPage ? 'max-w-full' : undefined">
        <MessageContent :class="fullPage ? 'w-full min-w-0' : undefined">
          <ChatProcess
            v-if="trace"
            :active="!draft || trace.tools.some((tool) => !tool.status)"
            :reasoning="trace.reasoning"
            :tools="trace.tools"
            class="mb-3"
          />
          <p v-else-if="activeTool" class="text-xs text-muted-foreground" role="status">
            {{ t("assistantChat.callingTool", { tool: activeTool }) }}
          </p>
          <ChatRichResponse
            v-if="draft && fullPage"
            id="draft"
            :text="draft"
            :enable-artifacts="false"
            streaming
          />
          <MessageResponse v-else-if="draft" :content="draft" />
          <Loader v-else-if="!trace" :size="16" :aria-label="t('assistantChat.thinking')" />
        </MessageContent>
      </Message>
      <p v-if="notice" class="text-xs text-muted-foreground" role="status">
        {{ t(`assistantChat.${notice}`) }}
      </p>
      <slot name="after" />
    </ConversationContent>
    <ConversationScrollButton v-if="!fullPage" :aria-label="t('assistantChat.scrollToLatest')" />
  </component>
</template>
