<script setup lang="ts">
import { ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import { useTimeoutFn } from "@vueuse/core";
import { ElMessage } from "element-plus";
import { Check, Copy } from "@lucide/vue";
import { copyToClipboard } from "~/utils/clipboard";

const props = defineProps<{ text: string; label?: string; inlineFeedback?: boolean }>();
const emit = defineEmits<{ result: [copied: boolean] }>();
const trigger = ref<HTMLButtonElement>();

const { t } = useI18n();
const copied = ref(false);
const { start: resetLater } = useTimeoutFn(() => (copied.value = false), 1500, {
  immediate: false,
});

watch(
  () => props.text,
  () => (copied.value = false),
);

async function copy(event: MouseEvent) {
  const button = event.currentTarget;
  const dialog =
    button instanceof HTMLElement
      ? button.closest<HTMLElement>('[role="dialog"], [role="alertdialog"]')
      : null;
  const text = props.text;
  const success = await copyToClipboard(text, dialog);
  if (props.text !== text || !trigger.value?.isConnected) return;
  copied.value = success;
  if (success) resetLater();
  else if (!props.inlineFeedback) ElMessage.error(t("common.copyFailed"));
  emit("result", success);
}
</script>

<template>
  <button
    ref="trigger"
    type="button"
    class="copy-button"
    :data-copied="copied || undefined"
    :aria-label="label ?? t('common.copy')"
    :title="copied ? t('common.copySuccess') : (label ?? t('common.copy'))"
    @click.stop="copy"
  >
    <component :is="copied ? Check : Copy" :size="13" :stroke-width="1.75" aria-hidden="true" />
  </button>
</template>

<style scoped>
.copy-button {
  display: inline-flex;
  width: 20px;
  height: 20px;
  flex: none;
  align-items: center;
  justify-content: center;
  padding: 0;
  border: 0;
  border-radius: var(--radius-control);
  background: transparent;
  color: var(--ep-text-color-placeholder);
  cursor: pointer;
  transition:
    color var(--xiaoai-motion),
    background-color var(--xiaoai-motion);
}

.copy-button:hover {
  background: var(--ep-fill-color-light);
  color: var(--ep-color-primary);
}

.copy-button:focus-visible {
  outline: 2px solid var(--ep-color-primary);
  outline-offset: 1px;
}

.copy-button[data-copied] {
  color: var(--ep-color-success);
}
</style>
