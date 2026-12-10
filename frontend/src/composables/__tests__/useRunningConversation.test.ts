import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { effectScope, nextTick, ref } from "vue";
import { readAssistantConversation } from "~/api/assistantChat";
import { useRunningConversation } from "../useRunningConversation";

const visibility = ref<DocumentVisibilityState>("visible");
vi.mock("@vueuse/core", () => ({ useDocumentVisibility: () => visibility }));
vi.mock("~/api/assistantChat", () => ({ readAssistantConversation: vi.fn() }));

const read = vi.mocked(readAssistantConversation);
const detail = (id: string, status: "RUNNING" | "SUCCEEDED") => ({
  conversation: { id, title: "Summary", updated_at: "", mode: "chat" as const },
  turns: [
    {
      id: "prompt",
      message: "Question",
      reply: null,
      status,
      proposals: [],
      artifacts: { sources: [], results: [], queries: [] },
    },
  ],
});
const cleanups: (() => void)[] = [];
function setup() {
  const scope = effectScope();
  const id = ref<string>();
  const settled = vi.fn();
  const follow = scope.run(() => useRunningConversation(id, settled))!;
  cleanups.push(() => scope.stop());
  return { id, settled, ...follow };
}
beforeEach(() => {
  vi.useFakeTimers();
  vi.resetAllMocks();
  visibility.value = "visible";
});
afterEach(() => {
  while (cleanups.length) cleanups.pop()?.();
  vi.useRealTimers();
});

describe("observing an existing server turn", () => {
  it("polls sequentially, updates only after completion, and stops when settled", async () => {
    read
      .mockResolvedValueOnce(detail("a", "RUNNING"))
      .mockResolvedValueOnce(detail("a", "SUCCEEDED"));
    const { id, settled } = setup();
    id.value = "a";
    await nextTick();
    await vi.advanceTimersByTimeAsync(3000);
    expect(settled).not.toHaveBeenCalled();
    await vi.advanceTimersByTimeAsync(3000);
    expect(settled).toHaveBeenCalledWith(detail("a", "SUCCEEDED"));
    await vi.advanceTimersByTimeAsync(6000);
    expect(read).toHaveBeenCalledTimes(2);
  });

  it("aborts old reads and discards a late answer when leaving the session", async () => {
    let release!: (reply: ReturnType<typeof detail>) => void;
    read.mockImplementation(
      () =>
        new Promise((resolve) => {
          release = resolve;
        }),
    );
    const { id, settled } = setup();
    id.value = "a";
    await nextTick();
    await vi.advanceTimersByTimeAsync(3000);
    const signal = read.mock.calls[0]![1]!;
    id.value = undefined;
    await nextTick();
    expect(signal.aborted).toBe(true);
    release(detail("a", "SUCCEEDED"));
    await Promise.resolve();
    expect(settled).not.toHaveBeenCalled();
    await vi.advanceTimersByTimeAsync(6000);
    expect(read).toHaveBeenCalledTimes(1);
  });

  it("does not poll in a hidden tab, rejects an incorrect session, and retries only on demand after failure", async () => {
    read
      .mockResolvedValueOnce(detail("other", "SUCCEEDED"))
      .mockResolvedValueOnce(detail("a", "SUCCEEDED"));
    const { id, settled, failed, retry } = setup();
    id.value = "a";
    visibility.value = "hidden";
    await nextTick();
    await vi.advanceTimersByTimeAsync(10000);
    expect(read).not.toHaveBeenCalled();
    visibility.value = "visible";
    await nextTick();
    await vi.advanceTimersByTimeAsync(3000);
    expect(failed.value).toBe(true);
    expect(settled).not.toHaveBeenCalled();
    await vi.advanceTimersByTimeAsync(9000);
    expect(read).toHaveBeenCalledTimes(1);
    retry();
    await nextTick();
    await vi.advanceTimersByTimeAsync(0);
    expect(failed.value).toBe(false);
    expect(settled).toHaveBeenCalledWith(detail("a", "SUCCEEDED"));
  });
});
