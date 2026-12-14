<script setup lang="ts">
import { ArrowUp, Square } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import { PromptInputSubmit, usePromptInput } from "~/components/ai-elements/prompt-input";
import { Button } from "~/components/ui/button";

defineProps<{ busy: boolean; loading: boolean }>();
defineEmits<{ stop: [] }>();
const { t } = useI18n();
const { textInput } = usePromptInput();
</script>
<template>
  <Button
    v-if="busy"
    type="button"
    variant="outline"
    size="icon"
    class="chat-submit chat-submit--stop"
    :aria-label="t('assistantChat.stop')"
    @click="$emit('stop')"
    ><Square aria-hidden="true"
  /></Button>
  <PromptInputSubmit
    v-else
    class="chat-submit"
    :disabled="loading || !textInput.trim()"
    :aria-label="t('assistantChat.send')"
    status="ready"
  >
    <ArrowUp aria-hidden="true" :size="16" :stroke-width="1.75" />
  </PromptInputSubmit>
</template>

<style scoped>
.chat-submit {
  width: 32px;
  height: 32px;
  border-radius: var(--radius-pill);
}

.chat-submit:not(:disabled, .chat-submit--stop) {
  border-color: var(--brand-primary);
  background: var(--brand-primary);
  color: var(--brand-on-primary);
}

.chat-submit:not(:disabled, .chat-submit--stop):is(:hover, :focus-visible) {
  border-color: var(--brand-hover);
  background: var(--brand-hover);
}

.chat-submit:disabled,
.chat-submit--stop {
  border-color: var(--stroke-default);
  background: var(--surface-subtle);
  color: var(--ink-muted);
  opacity: 1;
}

.chat-submit--stop:is(:hover, :focus-visible) {
  border-color: var(--stroke-strong);
  color: var(--ink-primary);
}

@media (width < 768px) {
  .chat-submit {
    width: 40px;
    height: 40px;
  }
}
</style>
