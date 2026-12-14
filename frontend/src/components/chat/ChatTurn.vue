<script setup lang="ts">
import { defineAsyncComponent } from "vue";
import { useI18n } from "vue-i18n";
import { RouterLink } from "vue-router";
import { Copy, Link, Pencil, RotateCcw, ThumbsDown, ThumbsUp } from "@lucide/vue";
import type { AssistantFeedback, AssistantRerun, AssistantTurn } from "~/api/assistantChat";
import Message from "~/components/ai-elements/message/Message.vue";
import MessageAction from "~/components/ai-elements/message/MessageAction.vue";
import MessageActions from "~/components/ai-elements/message/MessageActions.vue";
import MessageContent from "~/components/ai-elements/message/MessageContent.vue";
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
  rerunning: Set<string>;
  rerunResults: Record<string, AssistantRerun>;
  fullPage?: boolean;
  latest?: boolean;
  busy?: boolean;
  feedbackPending?: boolean;
  processOpen?: boolean;
  queriesDisabled?: boolean;
}
withDefaults(defineProps<Props>(), { processOpen: undefined });
const emit = defineEmits<{
  rerun: [turnId: string, queryId: string];
  copy: [];
  edit: [];
  retry: [];
  feedback: [rating: NonNullable<AssistantFeedback>];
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
    <p v-if="turn.status === 'FAILED' && showFailure" class="text-xs text-muted-foreground">
      {{ t("assistantChat.turnFailed") }}
    </p>
    <div
      v-if="turn.artifacts.sources.length"
      class="flex flex-wrap gap-1"
      :aria-label="t('assistantChat.sources')"
    >
      <RouterLink
        v-for="source in turn.artifacts.sources"
        :key="`${source.kind}:${source.id}`"
        :to="assistantSourcePath(source)"
        :title="source.label"
        class="source-chip"
      >
        <Link :size="13" /><span>{{ source.label }}</span>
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
      <el-button
        v-if="!queriesDisabled"
        link
        type="primary"
        :loading="rerunning.has(query.id)"
        @click="emit('rerun', turn.id, query.id)"
      >
        {{ t("assistantChat.rerunQuery") }}
      </el-button>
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
      class="turn-actions -ms-1.5 w-fit gap-0.5 text-muted-foreground motion-safe:transition-opacity"
      :class="{ 'turn-actions--latest': latest }"
    >
      <MessageAction
        v-if="turn.reply"
        :tooltip="t('assistantChat.copyReply')"
        @click="emit('copy')"
      >
        <Copy :size="15" />
      </MessageAction>
      <template v-if="turn.reply_id && turn.reply">
        <MessageAction
          :tooltip="t('assistantChat.like')"
          :aria-pressed="turn.feedback === 'UP'"
          :disabled="feedbackPending || busy"
          class="rating"
          @click="emit('feedback', 'UP')"
          ><ThumbsUp :size="15"
        /></MessageAction>
        <MessageAction
          :tooltip="t('assistantChat.dislike')"
          :aria-pressed="turn.feedback === 'DOWN'"
          :disabled="feedbackPending || busy"
          class="rating"
          @click="emit('feedback', 'DOWN')"
          ><ThumbsDown :size="15"
        /></MessageAction>
      </template>
      <MessageAction
        :tooltip="t('assistantChat.retryTurn')"
        :disabled="busy"
        @click="emit('retry')"
      >
        <RotateCcw :size="15" />
      </MessageAction>
      <MessageAction :tooltip="t('assistantChat.editTurn')" :disabled="busy" @click="emit('edit')">
        <Pencil :size="15" />
      </MessageAction>
    </MessageActions>
  </article>
</template>

<style scoped>
.source-chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  border: 1px solid var(--border);
  border-radius: var(--radius-pill);
  padding: 4px 8px;
  font-size: var(--font-size-support);
}

.source-chip:hover {
  color: var(--ep-color-primary);
  border-color: var(--ep-color-primary);
}

.rating[aria-pressed="true"] {
  color: var(--ep-color-primary);
  background: var(--ep-color-primary-light-9);
}

@media (hover: hover) {
  .chat-turn:not(:hover, :focus-within)
    .turn-actions:not(.turn-actions--latest, :has([aria-pressed="true"])) {
    opacity: 0;
  }
}
</style>
