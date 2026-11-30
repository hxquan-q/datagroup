<script setup lang="ts">
import { useI18n } from "vue-i18n";
import type { AssistantProposal, AssistantResult, AssistantTurn } from "~/api/assistantChat";
import {
  Conversation,
  ConversationContent,
  ConversationEmptyState,
  ConversationScrollButton,
} from "~/components/ai-elements/conversation";
import { Loader } from "~/components/ai-elements/loader";
import { Message, MessageContent, MessageResponse } from "~/components/ai-elements/message";
import ChatTurn from "./ChatTurn.vue";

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
}
defineProps<Props>();
const emit = defineEmits<{
  decide: [proposal: AssistantProposal, action: "apply" | "reject"];
  rerun: [turnId: string, queryId: string];
}>();
const { t } = useI18n();
</script>

<template>
  <Conversation v-loading="loading" class="min-h-0 flex-1" :aria-label="t('assistantChat.title')">
    <ConversationContent :class="contentClass">
      <ConversationEmptyState v-if="!turns.length && !busy && !loading">
        <slot name="empty" />
      </ConversationEmptyState>
      <ChatTurn
        v-for="turn in turns"
        :key="turn.id"
        :turn="turn"
        :show-failure="!busy && !notice"
        :proposal-busy="proposalBusy"
        :conflicts="conflicts"
        :rerunning="rerunning"
        :rerun-results="rerunResults"
        @decide="(proposal, action) => emit('decide', proposal, action)"
        @rerun="(turnId, queryId) => emit('rerun', turnId, queryId)"
      />
      <slot />
      <Message v-if="inFlight" from="user"
        ><MessageContent>{{ inFlight }}</MessageContent></Message
      >
      <Message v-if="busy" from="assistant">
        <MessageContent>
          <p v-if="activeTool" class="text-xs text-muted-foreground" role="status">
            {{ t("assistantChat.callingTool", { tool: activeTool }) }}
          </p>
          <MessageResponse v-if="draft" :content="draft" />
          <Loader v-else :size="16" :aria-label="t('assistantChat.thinking')" />
        </MessageContent>
      </Message>
      <p v-if="notice" class="text-xs text-muted-foreground" role="status">
        {{ t(`assistantChat.${notice}`) }}
      </p>
      <slot name="after" />
    </ConversationContent>
    <ConversationScrollButton />
  </Conversation>
</template>
