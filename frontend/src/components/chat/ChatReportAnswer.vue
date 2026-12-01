<script setup lang="ts">
import { computed, defineAsyncComponent } from "vue";
import type { AssistantResult } from "~/api/assistantChat";
import AssistantQueryResult from "~/components/assistant/AssistantQueryResult.vue";
import { splitAssistantReport } from "~/components/assistant/assistantReport";
import type { ChatArtifact } from "./rich/chatArtifact";

const ChatRichResponse = defineAsyncComponent(() => import("./rich/ChatRichResponse.vue"));

const props = defineProps<{
  id: string;
  reply: string;
  results: AssistantResult[];
  question?: string;
}>();
const emit = defineEmits<{ preview: [artifact: ChatArtifact] }>();
const segments = computed(() => splitAssistantReport(props.reply, props.results.length));
</script>

<template>
  <div class="chat-report-answer">
    <template v-for="(segment, index) in segments" :key="index">
      <ChatRichResponse
        v-if="segment.type === 'markdown'"
        :id="`${id}-part-${index}`"
        :text="segment.text"
        @preview="emit('preview', $event)"
      />
      <AssistantQueryResult
        v-else
        class="report-evidence"
        :result="results[segment.index]"
        :question="question"
      />
    </template>
  </div>
</template>

<style scoped>
.chat-report-answer {
  display: grid;
  min-width: 0;
  gap: 12px;
}

.chat-report-answer > :first-child {
  margin-block-start: 0;
}

.report-evidence {
  margin-block: 2px;
}
</style>
