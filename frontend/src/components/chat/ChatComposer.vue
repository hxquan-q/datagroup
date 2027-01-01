<script setup lang="ts">
import { useI18n } from "vue-i18n";
import ChatSubmitAction from "./ChatSubmitAction.vue";
import {
  PromptInput,
  PromptInputBody,
  PromptInputFooter,
  PromptInputTextarea,
} from "~/components/ai-elements/prompt-input";

interface Props {
  busy: boolean;
  loading: boolean;
  submitDisabled?: boolean;
  input: string;
  formClass?: string;
}
defineProps<Props>();
const emit = defineEmits<{ send: [text: string]; stop: []; draft: [text: string] }>();
const { t } = useI18n();
</script>

<template>
  <PromptInput :initial-input="input" :class="formClass" @submit="({ text }) => emit('send', text)">
    <PromptInputBody>
      <slot name="textarea">
        <PromptInputTextarea
          :disabled="busy || loading"
          maxlength="8000"
          :placeholder="t('assistantChat.placeholder')"
          :aria-label="t('assistantChat.message')"
          @input="emit('draft', ($event.target as HTMLTextAreaElement).value)"
        />
      </slot>
    </PromptInputBody>
    <PromptInputFooter>
      <div class="flex min-w-0 flex-1"><slot name="tools" /></div>
      <ChatSubmitAction :busy="busy" :loading="loading || !!submitDisabled" @stop="emit('stop')" />
    </PromptInputFooter>
  </PromptInput>
</template>
