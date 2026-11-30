<script setup lang="ts">
import { useI18n } from "vue-i18n";
import { Square } from "@lucide/vue";
import {
  PromptInput,
  PromptInputBody,
  PromptInputFooter,
  PromptInputSubmit,
  PromptInputTextarea,
} from "~/components/ai-elements/prompt-input";

interface Props {
  busy: boolean;
  loading: boolean;
  input: string;
  formClass?: string;
}
defineProps<Props>();
const emit = defineEmits<{ send: [text: string]; stop: [] }>();
const { t } = useI18n();
</script>

<template>
  <PromptInput :initial-input="input" :class="formClass" @submit="({ text }) => emit('send', text)">
    <PromptInputBody>
      <PromptInputTextarea
        :disabled="busy || loading"
        maxlength="8000"
        :placeholder="t('assistantChat.placeholder')"
        :aria-label="t('assistantChat.message')"
      />
    </PromptInputBody>
    <PromptInputFooter>
      <slot name="tools" />
      <span class="flex-1" />
      <el-button v-if="busy" :aria-label="t('assistantChat.stop')" @click="emit('stop')"
        ><Square :size="16"
      /></el-button>
      <PromptInputSubmit
        v-else
        :disabled="loading"
        :aria-label="t('assistantChat.send')"
        status="ready"
      />
    </PromptInputFooter>
  </PromptInput>
</template>
