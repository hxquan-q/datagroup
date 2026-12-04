import { useZIndex } from "element-plus";
import { ref, watch, type Ref } from "vue";

/**
 * Reka overlays (components/ui) take their z-index from Element Plus's counter when they open,
 * so the layer opened last sits on top: a confirm() over an el-dialog, and Reka overlays above a
 * v-loading mask (z-index 2000).
 *
 * Stacking alone does not make Element Plus popper controls (date picker, cascader, tree select)
 * usable inside a Reka dialog, sheet or popover: their panels teleport to body, outside the Reka
 * focus trap, and a modal Reka layer turns off pointer events on body. Render them with
 * `:teleported="false"` there.
 */
export function useOverlayZIndex(open: Ref<boolean>): Ref<number | undefined> {
  const { nextZIndex } = useZIndex();
  const zIndex = ref<number>();
  watch(
    open,
    (value) => {
      if (value) zIndex.value = nextZIndex();
    },
    { immediate: true },
  );
  return zIndex;
}

/**
 * `@interact-outside` handler for modal Reka dialogs and sheets: clicking a toast (its close
 * button, say) must not dismiss the dialog underneath.
 */
export function keepOpenOnToast(event: CustomEvent<{ originalEvent: Event }>) {
  const target = event.detail.originalEvent.target;
  if (target instanceof Element && target.closest("[data-sonner-toaster]")) event.preventDefault();
}
