<script setup lang="ts">
import { Square } from "@lucide/vue";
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
    :aria-label="t('assistantChat.stop')"
    @click="$emit('stop')"
    ><Square aria-hidden="true"
  /></Button>
  <PromptInputSubmit
    v-else
    :disabled="loading || !textInput.trim()"
    :aria-label="t('assistantChat.send')"
    status="ready"
  />
</template>
