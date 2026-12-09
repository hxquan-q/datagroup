import type { InjectionKey } from "vue";

/** A bounded child supplies its own named content regions instead of another outer scroller. */
export const claimSectionWorkspaceBodies: InjectionKey<() => () => void> = Symbol(
  "claimSectionWorkspaceBodies",
);
