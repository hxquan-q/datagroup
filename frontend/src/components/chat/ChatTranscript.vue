<script setup lang="ts">
import { computed, defineAsyncComponent, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import type {
  AssistantFeedback,
  AssistantRerun,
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
import Message from "~/components/ai-elements/message/Message.vue";
import MessageContent from "~/components/ai-elements/message/MessageContent.vue";
import type { TurnFailure } from "~/components/assistant/assistantFailure";
import { useAssistantToolLabel } from "~/components/assistant/assistantToolLabel";
import { useStreamingReveal } from "~/composables/useStreamingReveal";
import ChatProcess from "./ChatProcess.vue";
import ChatTurn from "./ChatTurn.vue";
import ChatViewport from "./ChatViewport.vue";
import type { ChatArtifact } from "./rich/chatArtifact";

const ChatRichResponse = defineAsyncComponent(() => import("./rich/ChatRichResponse.vue"));
const MessageResponse = defineAsyncComponent(
  () => import("~/components/ai-elements/message/MessageResponse.vue"),
);

interface Props {
  turns: AssistantTurn[];
  targetQuestion?: { turnId: string; keyword: string };
  busy: boolean;
  loading: boolean;
  activeTool: string;
  draft: string;
  inFlight: string;
  notice: string;
  /** Known failure causes by turn ID. */
  failures?: Record<string, TurnFailure>;
  rerunning: Set<string>;
  rerunResults: Record<string, AssistantRerun>;
  contentClass?: string;
  fullPage?: boolean;
  scrollId?: string;
  turnsLocked?: boolean;
  trace?: { reasoning: string; tools: AssistantToolEvent[] };
  feedbackPending?: Set<string>;
  gapReportPending?: Set<string>;
  gapReported?: Set<string>;
  queriesDisabled?: boolean;
}
const props = defineProps<Props>();
const emit = defineEmits<{
  rerun: [turnId: string, queryId: string];
  copy: [turn: AssistantTurn];
  edit: [turn: AssistantTurn];
  retry: [turn: AssistantTurn];
  feedback: [turn: AssistantTurn, rating: NonNullable<AssistantFeedback>];
  reportGap: [turn: AssistantTurn];
  preview: [artifact: ChatArtifact];
}>();
const { t } = useI18n();
const toolLabel = useAssistantToolLabel();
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
            targetQuestion,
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
        :data-chat-turn-id="ownViewport ? turn.id : undefined"
        :turn="turn"
        :highlight="targetQuestion?.turnId === turn.id ? targetQuestion.keyword : undefined"
        :show-failure="!busy || !!inFlight || index < displayedTurns.length - 1"
        :failure="failures?.[turn.id]"
        :rerunning="rerunning"
        :rerun-results="rerunResults"
        :full-page="fullPage"
        :latest="!busy && index === displayedTurns.length - 1"
        :process-open="index === displayedTurns.length - 1 ? liveProcessOpen : undefined"
        :busy="busy || turnsLocked || turn.status === 'RUNNING'"
        :feedback-pending="!!turn.reply_id && feedbackPending?.has(turn.reply_id)"
        :gap-report-pending="!!gapReportPending?.has(turn.id)"
        :gap-reported="!!gapReported?.has(turn.id)"
        :queries-disabled="queriesDisabled"
        @rerun="(turnId, queryId) => emit('rerun', turnId, queryId)"
        @copy="emit('copy', turn)"
        @edit="emit('edit', turn)"
        @retry="emit('retry', turn)"
        @feedback="emit('feedback', turn, $event)"
        @report-gap="emit('reportGap', turn)"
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
              {{ t("assistantChat.callingTool", { tool: toolLabel(activeTool) }) }}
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
