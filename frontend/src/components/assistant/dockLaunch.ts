import type { AssistantDockLaunchPayload } from "~/composables/useAssistantDock";

export interface DockLaunchDeps {
  isBusy: () => boolean;
  isOpen: () => boolean;
  setOpen: (open: boolean) => void;
  openReading: () => void;
  setPending: (payload: AssistantDockLaunchPayload | null) => void;
  runLaunch: (payload: AssistantDockLaunchPayload) => void | Promise<void>;
  notifyBusy: () => void;
}

/**
 * Routes a QA-page "Fix with assistant" launch request into the dock without silently dropping clicks.
 * When the assistant is busy, opens the dock to show the active turn, emits a visible warning, and leaves the
 * in-flight request uninterrupted.
 */
export function handleDockLaunch(
  payload: AssistantDockLaunchPayload | null | undefined,
  deps: DockLaunchDeps,
): "ignored" | "busy" | "queued" | "started" {
  const prompt = payload?.prompt?.trim();
  if (!prompt || !payload) return "ignored";
  if (deps.isBusy()) {
    deps.setPending(null);
    deps.setOpen(true);
    deps.openReading();
    deps.notifyBusy();
    return "busy";
  }
  if (!deps.isOpen()) {
    deps.setPending(payload);
    deps.setOpen(true);
    return "queued";
  }
  void deps.runLaunch(payload);
  return "started";
}
