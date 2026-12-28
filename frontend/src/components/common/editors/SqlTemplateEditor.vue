<!-- frontend/src/components/common/editors/SqlTemplateEditor.vue -->
<script setup lang="ts">
import { Button } from "~/components/ui/button";
import { useId } from "vue";
import { useVModel } from "@vueuse/core";
import { sql } from "@codemirror/lang-sql";
import { Maximize2, Minimize2 } from "@lucide/vue";
import { autocompletion } from "@codemirror/autocomplete";
import { bracketMatching } from "@codemirror/language";
import { useI18n } from "vue-i18n";
import { useCodeMirror } from "~/composables/useCodeMirror";
import { useEditorFullscreen } from "~/composables/useEditorFullscreen";
import { templateDecorations } from "~/utils/codemirror/template-decorations";
import { templateCompletions } from "~/utils/codemirror/completions/template-completions";
import { templateAutoClose } from "~/utils/codemirror/completions/template-auto-close";

const { t } = useI18n();

const props = defineProps<{
  modelValue: string;
  label: string;
  required?: boolean;
}>();

const emit = defineEmits<{
  (e: "update:modelValue", v: string): void;
}>();

const { isFullscreen, toggle } = useEditorFullscreen();

const labelId = useId();
const cm = useCodeMirror({
  labelledBy: labelId,
  required: props.required,
  modelValue: useVModel(props, "modelValue", emit),
  extensions: [
    sql(),
    autocompletion({ override: [templateCompletions(t)] }),
    templateAutoClose(),
    templateDecorations(),
    bracketMatching(),
  ],
  placeholder: `SELECT * FROM {{{table}}} {{#where}} {{#if id}}AND id = {{id}}{{/if}} {{/where}}`,
});
</script>

<template>
  <div class="w-full" :class="{ 'cm-editor-fullscreen': isFullscreen }">
    <div class="flex items-center justify-between mb-1">
      <span :id="labelId" class="text-sm text-[var(--ep-text-color-primary)]">
        <span v-if="required" aria-hidden="true" class="text-[var(--ep-color-danger)] mr-0.5"
          >*</span
        >{{ label }}
      </span>
      <Button
        type="button"
        variant="ghost"
        size="icon-sm"
        :aria-label="isFullscreen ? t('common.exitFullscreen') : t('common.fullscreen')"
        @click="toggle"
        ><component :is="isFullscreen ? Minimize2 : Maximize2" aria-hidden="true"
      /></Button>
    </div>
    <div :ref="cm.containerRef" class="cm-editor-wrapper flex-1" />
  </div>
</template>
