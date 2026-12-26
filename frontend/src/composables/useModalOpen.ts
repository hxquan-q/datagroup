import { onScopeDispose, readonly, ref, type Ref } from "vue";

const modalSelector = '[role="dialog"], [role="alertdialog"]';

function visibleModalOnScreen(): boolean {
  return [...document.querySelectorAll<HTMLElement>(modalSelector)].some(
    (element) =>
      element.dataset.state !== "closed" &&
      element.getClientRects().length > 0 &&
      getComputedStyle(element).visibility !== "hidden",
  );
}

/**
 * Whether a modal dialog is on screen. A MutationObserver follows dialogs from every layer
 * (Reka dialogs, alert dialogs, sheets and Element Plus dialogs) instead of each one registering.
 */
export function useModalOpen(): Readonly<Ref<boolean>> {
  const open = ref(visibleModalOnScreen());
  let frame = 0;
  const update = () => {
    frame = 0;
    open.value = visibleModalOnScreen();
  };
  const scheduleUpdate = () => {
    frame ||= requestAnimationFrame(update);
  };
  const observer = new MutationObserver((mutations) => {
    const changed = mutations.some(
      (mutation) =>
        mutation.type === "attributes" ||
        [...mutation.addedNodes, ...mutation.removedNodes].some(
          (node) => node.nodeType === Node.ELEMENT_NODE,
        ),
    );
    if (changed) scheduleUpdate();
  });
  observer.observe(document.body, {
    childList: true,
    subtree: true,
    attributes: true,
    attributeFilter: ["style", "class", "data-state"],
  });
  onScopeDispose(() => {
    observer.disconnect();
    if (frame) cancelAnimationFrame(frame);
  });
  return readonly(open);
}
