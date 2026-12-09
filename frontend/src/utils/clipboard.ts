/**
 * Copies the given text to the clipboard.
 * Supports both modern navigator.clipboard (in secure contexts like HTTPS/localhost)
 * and fallback document.execCommand('copy') (in non-secure contexts like HTTP deployments).
 */
export async function copyToClipboard(
  text: string,
  fallbackContainer?: HTMLElement | null,
): Promise<boolean> {
  if (!text) {
    return false;
  }

  // 1. Try modern Clipboard API if supported
  if (
    typeof navigator !== "undefined" &&
    navigator.clipboard &&
    typeof navigator.clipboard.writeText === "function"
  ) {
    try {
      await navigator.clipboard.writeText(text);
      return true;
    } catch {
      // Fall through to fallback if writeText fails
    }
  }

  // 2. Fallback to document.execCommand('copy') for non-secure context (e.g. HTTP deployment)
  if (typeof document !== "undefined" && typeof document.createElement === "function") {
    const textarea = document.createElement("textarea");
    const previouslyFocused = document.activeElement;
    textarea.value = text;
    textarea.readOnly = true;
    textarea.tabIndex = -1;
    textarea.style.position = "fixed";
    textarea.style.top = "0";
    textarea.style.left = "-9999px";
    textarea.style.opacity = "0";
    textarea.style.pointerEvents = "none";

    // Focus-trapped dialogs must keep this temporary selection inside their content.
    const container = fallbackContainer?.isConnected ? fallbackContainer : document.body;
    try {
      container.appendChild(textarea);
      textarea.focus({ preventScroll: true });
      textarea.select();
      return document.execCommand("copy");
    } catch {
      return false;
    } finally {
      const wasFocused = document.activeElement === textarea;
      textarea.remove();
      if (wasFocused && previouslyFocused instanceof HTMLElement && previouslyFocused.isConnected) {
        previouslyFocused.focus({ preventScroll: true });
      }
    }
  }

  return false;
}
