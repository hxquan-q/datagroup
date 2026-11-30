<script setup lang="ts">
import { toRef } from "vue";
import { sql } from "@codemirror/lang-sql";
import { EditorState } from "@codemirror/state";
import { EditorView } from "@codemirror/view";
import { useCodeMirror } from "~/composables/useCodeMirror";

const props = defineProps<{ value: string; label: string }>();
const { containerRef } = useCodeMirror({
  modelValue: toRef(props, "value"),
  extensions: [
    sql(),
    EditorState.readOnly.of(true),
    EditorView.editable.of(false),
    EditorView.contentAttributes.of({ tabindex: "0", "aria-label": props.label }),
    EditorView.lineWrapping,
  ],
});
</script>

<template>
  <div ref="containerRef" class="sql-viewer min-w-0" />
</template>

<style scoped>
.sql-viewer :deep(.cm-editor) {
  min-height: 0;
  max-height: 320px;
}
</style>
