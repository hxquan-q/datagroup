import { computed, type WritableComputedRef } from "vue";

export interface DialogModelOptions {
  open: () => boolean;
  busy: () => boolean;
  update: (open: boolean) => void;
}

export interface DialogModel {
  visible: WritableComputedRef<boolean>;
  /** Closes the dialog after a successful action, even while its busy flag is still set. */
  closeAfterSuccess: () => void;
  /** Closes the dialog on user request; ignored while busy. */
  close: () => void;
}

/** Model of a dialog that blocks user dismissal while its action is running. */
export function createDialogModel(options: DialogModelOptions): DialogModel {
  const visible = computed({
    get: () => options.open(),
    set: (value: boolean) => {
      if (!value && options.busy()) return;
      options.update(value);
    },
  });
  return {
    visible,
    closeAfterSuccess: () => options.update(false),
    close: () => {
      if (options.busy()) return;
      options.update(false);
    },
  };
}
