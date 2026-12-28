import { shallowRef, type Ref } from "vue";

export interface ConfirmOptions {
  title: string;
  description?: string;
  confirmText?: string;
  cancelText?: string;
  /** Validated text for a single-field action such as renaming a conversation. */
  input?: { label: string; model: Ref<string>; error: Readonly<Ref<string>> };
  /** `danger` styles the confirm button as destructive, for deletes and other irreversible actions. */
  tone?: "default" | "danger";
}

export interface ConfirmRequest extends ConfirmOptions {
  resolve: (confirmed: boolean) => void;
}

/** The request shown by ConfirmDialogHost, which App.vue mounts once. */
export const confirmRequest = shallowRef<ConfirmRequest>();

/**
 * Asks the user to confirm an action. Resolves `true` on confirm and `false` on cancel, Escape,
 * or when a newer confirm() replaces this one.
 */
export function confirm(options: ConfirmOptions): Promise<boolean> {
  confirmRequest.value?.resolve(false);
  return new Promise((resolve) => {
    confirmRequest.value = { ...options, resolve };
  });
}

/** Closes the current request with the user's answer. */
export function settleConfirm(confirmed: boolean) {
  const request = confirmRequest.value;
  if (!request) return;
  confirmRequest.value = undefined;
  request.resolve(confirmed);
}
