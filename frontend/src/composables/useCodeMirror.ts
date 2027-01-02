// frontend/src/composables/useCodeMirror.ts
import { ref, watch, onMounted, onBeforeUnmount, type Ref, shallowRef } from "vue";
import { history, historyKeymap, standardKeymap } from "@codemirror/commands";
import { EditorView, keymap, placeholder as cmPlaceholder } from "@codemirror/view";
import { EditorState } from "@codemirror/state";
import type { Extension } from "@codemirror/state";
import type { ViewUpdate } from "@codemirror/view";
import { xiaoaiEditorTheme } from "~/components/editor/xiaoaiCmTheme";

/** Replace a cross-line selection from the input event before the browser joins line elements. */
const replaceSelectedLines = EditorView.domEventHandlers({
  beforeinput(event, view) {
    const { state } = view;
    if (
      event.inputType !== "insertText" ||
      event.data === null ||
      !event.cancelable ||
      event.isComposing ||
      view.composing ||
      state.readOnly ||
      !state.facet(EditorView.editable)
    )
      return false;
    const { from, to } = state.selection.main;
    if (to <= state.doc.lineAt(from).to) return false;
    view.dispatch(state.replaceSelection(event.data), {
      userEvent: "input.type",
      scrollIntoView: true,
    });
    return true;
  },
});

interface UseCodeMirrorOptions {
  modelValue: Ref<string>;
  extensions: Extension[];
  placeholder?: string;
  labelledBy?: string;
  required?: boolean;
}

export function useCodeMirror(options: UseCodeMirrorOptions) {
  const containerRef = ref<HTMLElement | null>(null);
  const editorView = shallowRef<EditorView | null>(null);
  let cleanupMousedown: (() => void) | null = null;

  function createState(doc: string) {
    return EditorState.create({
      doc,
      extensions: [
        xiaoaiEditorTheme,
        options.labelledBy
          ? EditorView.contentAttributes.of({
              "aria-labelledby": options.labelledBy,
              "aria-multiline": "true",
              "aria-required": String(Boolean(options.required)),
            })
          : [],
        ...options.extensions,
        history(),
        keymap.of([...historyKeymap, ...standardKeymap]),
        replaceSelectedLines,
        options.placeholder ? cmPlaceholder(options.placeholder) : [],
        EditorView.updateListener.of((update: ViewUpdate) => {
          if (update.docChanged && !update.state.readOnly) {
            const newValue = update.state.doc.toString();
            if (newValue !== options.modelValue.value) {
              options.modelValue.value = newValue;
            }
          }
        }),
      ],
    });
  }

  onMounted(() => {
    if (!containerRef.value) return;
    editorView.value = new EditorView({
      state: createState(options.modelValue.value),
      parent: containerRef.value,
    });

    // Click below .cm-content → move cursor to end & focus.
    // CM6 binds mouse events only to .cm-content, so clicks in the empty
    // area created by min-height are not captured. We handle them here.
    const handleMousedown = (e: MouseEvent) => {
      const view = editorView.value;
      if (!view) return;
      if (e.clientY > view.contentDOM.getBoundingClientRect().bottom) {
        e.preventDefault();
        const endPos = view.state.doc.length;
        view.dispatch({ selection: { anchor: endPos } });
        view.focus();
      }
    };
    const editorDom = editorView.value.dom;
    editorDom.addEventListener("mousedown", handleMousedown);
    cleanupMousedown = () => editorDom.removeEventListener("mousedown", handleMousedown);
  });

  // Each document loaded by the parent has its own undo history.
  watch(options.modelValue, (newVal) => {
    const view = editorView.value;
    if (view && newVal !== view.state.doc.toString()) {
      view.setState(createState(newVal));
    }
  });

  onBeforeUnmount(() => {
    cleanupMousedown?.();
    editorView.value?.destroy();
    editorView.value = null;
  });

  return { containerRef, editorView };
}
