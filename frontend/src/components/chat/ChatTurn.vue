<script setup lang="ts">
import { useI18n } from "vue-i18n";
import { RouterLink } from "vue-router";
import { Link } from "@lucide/vue";
import type { AssistantProposal, AssistantResult, AssistantTurn } from "~/api/assistantChat";
import { Message, MessageContent, MessageResponse } from "~/components/ai-elements/message";
import AssistantQueryResult from "~/components/assistant/AssistantQueryResult.vue";
import { assistantSourcePath } from "~/components/assistant/assistantRoute";
import ChatProposal from "./ChatProposal.vue";

interface Props {
  turn: AssistantTurn;
  showFailure: boolean;
  proposalBusy: Set<string>;
  conflicts: Set<string>;
  rerunning: Set<string>;
  rerunResults: Record<string, AssistantResult[]>;
}
defineProps<Props>();
const emit = defineEmits<{
  decide: [proposal: AssistantProposal, action: "apply" | "reject"];
  rerun: [turnId: string, queryId: string];
}>();
const { t } = useI18n();
</script>

<template>
  <article class="flex min-w-0 flex-col gap-2">
    <Message from="user"
      ><MessageContent>{{ turn.message }}</MessageContent></Message
    >
    <Message v-if="turn.reply" from="assistant">
      <MessageContent><MessageResponse :content="turn.reply" /></MessageContent>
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
    <AssistantQueryResult v-for="(result, i) in turn.artifacts.results" :key="i" :result="result" />
    <div v-for="query in turn.artifacts.queries" :key="query.id">
      <el-button
        link
        type="primary"
        :loading="rerunning.has(query.id)"
        @click="emit('rerun', turn.id, query.id)"
      >
        {{ t("assistantChat.rerunQuery") }}
      </el-button>
      <AssistantQueryResult
        v-for="(result, i) in rerunResults[query.id]"
        :key="i"
        :result="result"
      />
      <p v-if="rerunResults[query.id]?.length === 0" class="text-xs text-muted-foreground">
        {{ t("assistantChat.emptyResult") }}
      </p>
    </div>

    <ChatProposal
      v-for="proposal in turn.proposals"
      :key="proposal.id"
      :proposal="proposal"
      :busy="proposalBusy.has(proposal.id)"
      :conflict="conflicts.has(proposal.id)"
      @decide="emit('decide', proposal, $event)"
    />
  </article>
</template>

<style scoped>
.source-chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  border: 1px solid var(--border);
  border-radius: 12px;
  padding: 4px 8px;
  font-size: 12px;
}

.source-chip:hover {
  color: var(--ep-color-primary);
  border-color: var(--ep-color-primary);
}
</style>
