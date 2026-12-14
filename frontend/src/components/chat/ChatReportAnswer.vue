<script setup lang="ts">
import { computed, defineAsyncComponent } from "vue";
import type { AssistantResult } from "~/api/assistantChat";
import { splitAssistantReport } from "~/components/assistant/assistantReport";
import type { ChatArtifact } from "./rich/chatArtifact";

const ChatRichResponse = defineAsyncComponent(() => import("./rich/ChatRichResponse.vue"));
const AssistantQueryResult = defineAsyncComponent(
  () => import("~/components/assistant/AssistantQueryResult.vue"),
);

interface Props {
  id: string;
  reply: string;
  results: AssistantResult[];
  question?: string;
}

interface Emits {
  (e: "preview", artifact: ChatArtifact): void;
}

const props = defineProps<Props>();
const emit = defineEmits<Emits>();
const segments = computed(() => splitAssistantReport(props.reply, props.results.length));
</script>

<template>
  <div class="grid min-w-0 gap-3">
    <template v-for="(segment, index) in segments" :key="index">
      <ChatRichResponse
        v-if="segment.type === 'markdown'"
        :id="`${id}-part-${index}`"
        :text="segment.text"
        @preview="emit('preview', $event)"
      />
      <AssistantQueryResult
        v-else
        class="my-0.5"
        :result="results[segment.index]"
        :question="question"
      />
    </template>
  </div>
</template>
