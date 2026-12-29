<script setup lang="ts">
import { Button } from "~/components/ui/button";
import {
  Copy,
  Flag,
  Link,
  LoaderCircle,
  Pencil,
  RotateCcw,
  ThumbsDown,
  ThumbsUp,
} from "@lucide/vue";
import { defineAsyncComponent } from "vue";
import { useI18n } from "vue-i18n";
import { RouterLink } from "vue-router";
import {
  canReportFailureGap,
  type AssistantFeedback,
  type AssistantRerun,
  type AssistantTurn,
} from "~/api/assistantChat";
import Message from "~/components/ai-elements/message/Message.vue";
import MessageAction from "~/components/ai-elements/message/MessageAction.vue";
import MessageActions from "~/components/ai-elements/message/MessageActions.vue";
import MessageContent from "~/components/ai-elements/message/MessageContent.vue";
import type { TurnFailure } from "~/components/assistant/assistantFailure";
import { assistantSourcePath } from "~/components/assistant/assistantRoute";
import ChatProcess from "./ChatProcess.vue";
import ChatReportAnswer from "./ChatReportAnswer.vue";
import type { ChatArtifact } from "./rich/chatArtifact";

const MessageResponse = defineAsyncComponent(
  () => import("~/components/ai-elements/message/MessageResponse.vue"),
);
const AssistantQueryResult = defineAsyncComponent(
  () => import("~/components/assistant/AssistantQueryResult.vue"),
);

interface Props {
  turn: AssistantTurn;
  showFailure: boolean;
  /** Why the latest attempt failed; undefined when unknown or not failed. */
  failure?: TurnFailure;
  rerunning: Set<string>;
  rerunResults: Record<string, AssistantRerun>;
  fullPage?: boolean;
  latest?: boolean;
  busy?: boolean;
  feedbackPending?: boolean;
  gapReportPending?: boolean;
  gapReported?: boolean;
  processOpen?: boolean;
  queriesDisabled?: boolean;
}
withDefaults(defineProps<Props>(), { processOpen: undefined, failure: undefined });
const emit = defineEmits<{
  rerun: [turnId: string, queryId: string];
  copy: [];
  edit: [];
  retry: [];
  feedback: [rating: NonNullable<AssistantFeedback>];
  reportGap: [];
  preview: [artifact: ChatArtifact];
}>();
const { t } = useI18n();
</script>

<template>
  <article class="chat-turn flex min-w-0 flex-col gap-2">
    <Message from="user"
      ><MessageContent :class="fullPage ? 'whitespace-pre-wrap break-words' : undefined">
        {{ turn.message }}
      </MessageContent></Message
    >
    <Message
      v-if="turn.reply || (fullPage && (turn.trace?.reasoning || turn.trace?.tools.length))"
      from="assistant"
      :class="fullPage ? 'mt-3 max-w-full' : undefined"
    >
      <MessageContent :class="fullPage ? 'w-full min-w-0 gap-3' : undefined">
        <ChatProcess
          v-if="fullPage && turn.trace && (turn.trace.reasoning || turn.trace.tools.length)"
          :reasoning="turn.trace.reasoning"
          :tools="turn.trace.tools"
          :default-open="processOpen"
        />
        <ChatReportAnswer
          v-if="fullPage && turn.reply"
          :id="turn.reply_id ?? turn.id"
          :reply="turn.reply"
          :results="turn.artifacts.results"
          :question="turn.message"
          @preview="emit('preview', $event)"
        />
        <MessageResponse v-else-if="turn.reply" :content="turn.reply" />
      </MessageContent>
    </Message>
    <p
      v-if="turn.reply && turn.trace?.completion"
      class="text-xs text-muted-foreground"
      role="note"
    >
      {{ t(`assistantChat.incomplete.${turn.trace.completion}`) }}
    </p>
    <p
      v-if="showFailure && (failure || turn.status === 'FAILED')"
      class="turn-failed-notice"
      role="status"
    >
      {{ t(`assistantChat.${failure ?? "turnFailed"}`) }}
      <template v-if="turn.reply">{{ t("assistantChat.previousAnswerKept") }}</template>
    </p>
    <div
      v-if="turn.artifacts.sources.length"
      class="flex flex-wrap gap-1.5"
      :aria-label="t('assistantChat.sources')"
    >
      <RouterLink
        v-for="source in turn.artifacts.sources"
        :key="`${source.kind}:${source.id}`"
        :to="assistantSourcePath(source)"
        :title="source.label"
        class="source-chip"
      >
        <Link :size="13" aria-hidden="true" /><span>{{ source.label }}</span>
      </RouterLink>
    </div>
    <template v-if="!fullPage || !turn.reply">
      <AssistantQueryResult
        v-for="(result, i) in turn.artifacts.results"
        :key="i"
        :result="result"
        :question="turn.message"
      />
    </template>
    <div v-for="query in turn.artifacts.queries" :key="query.id">
      <Button
        v-if="!queriesDisabled"
        type="button"
        variant="link"
        :disabled="rerunning.has(query.id)"
        @click="emit('rerun', turn.id, query.id)"
        ><LoaderCircle
          v-if="rerunning.has(query.id)"
          class="animate-spin motion-reduce:animate-none"
          aria-hidden="true"
        />
        {{ t(query.kind === "sql" ? "assistantChat.rerunAdHocQuery" : "assistantChat.rerunQuery") }}
      </Button>
      <AssistantQueryResult
        v-for="(result, i) in rerunResults[query.id]?.results"
        :key="i"
        :result="result"
        :question="turn.message"
      />
      <p v-if="rerunResults[query.id]?.denied" class="text-xs text-muted-foreground">
        {{ t("assistantChat.rerunPermissionDenied") }}
      </p>
      <p
        v-else-if="rerunResults[query.id]?.results.length === 0"
        class="text-xs text-muted-foreground"
      >
        {{ t("assistantChat.emptyResult") }}
      </p>
    </div>

    <slot name="proposals" :proposals="turn.proposals" />
    <MessageActions
      v-if="fullPage"
      class="turn-actions mt-0.5 -ms-1.5 w-fit gap-1 text-muted-foreground motion-safe:transition-opacity"
      :class="{ 'turn-actions--latest': latest }"
    >
      <MessageAction
        v-if="turn.reply"
        :tooltip="t('assistantChat.copyReply')"
        @click="emit('copy')"
      >
        <Copy :size="15" aria-hidden="true" />
      </MessageAction>
      <template v-if="turn.reply_id && turn.reply">
        <MessageAction
          :tooltip="t('assistantChat.like')"
          :aria-pressed="turn.feedback === 'UP'"
          :disabled="feedbackPending || busy"
          class="rating"
          @click="emit('feedback', 'UP')"
          ><ThumbsUp :size="15" aria-hidden="true"
        /></MessageAction>
        <MessageAction
          :tooltip="t('assistantChat.dislike')"
          :aria-pressed="turn.feedback === 'DOWN'"
          :disabled="feedbackPending || busy"
          class="rating"
          @click="emit('feedback', 'DOWN')"
          ><ThumbsDown :size="15" aria-hidden="true"
        /></MessageAction>
      </template>
      <template v-if="canReportFailureGap(turn)">
        <MessageAction
          :tooltip="gapReported ? t('chatFeedback.reported') : t('chatFeedback.reportFailure')"
          :disabled="busy || gapReportPending || gapReported"
          @click="emit('reportGap')"
        >
          <Flag :size="15" aria-hidden="true" />
        </MessageAction>
        <span v-if="gapReported" class="px-1 text-xs text-muted-foreground" role="status">{{
          t("chatFeedback.reported")
        }}</span>
      </template>
      <MessageAction
        :tooltip="t('assistantChat.retryTurn')"
        :disabled="busy"
        @click="emit('retry')"
      >
        <RotateCcw :size="15" aria-hidden="true" />
      </MessageAction>
      <MessageAction :tooltip="t('assistantChat.editTurn')" :disabled="busy" @click="emit('edit')">
        <Pencil :size="15" aria-hidden="true" />
      </MessageAction>
    </MessageActions>
  </article>
</template>

<style scoped>
.turn-failed-notice {
  margin: 0;
  padding: 8px 12px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.5;
}

.source-chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-pill);
  padding: 4px 10px;
  background: var(--surface-default);
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.4;
  text-decoration: none;
  transition:
    background-color var(--xiaoai-motion),
    border-color var(--xiaoai-motion),
    color var(--xiaoai-motion);
}

.source-chip:hover {
  background: var(--brand-soft);
  border-color: var(--selection-border);
  color: var(--brand-link);
}

.source-chip:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: 2px;
}

.rating[aria-pressed="true"] {
  background: var(--brand-soft);
  color: var(--brand-link);
}

@media (hover: hover) {
  .chat-turn:not(:hover, :focus-within)
    .turn-actions:not(.turn-actions--latest, :has([aria-pressed="true"])) {
    opacity: 0;
  }
}
</style>
