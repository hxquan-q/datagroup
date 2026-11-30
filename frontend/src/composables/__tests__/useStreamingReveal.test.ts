import { effectScope, nextTick, ref } from "vue";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { useStreamingReveal } from "../useStreamingReveal";

let frames = new Map<number, FrameRequestCallback>();
let frameId = 0;
let now = 0;

function advance(ms: number) {
  now += ms;
  const pending = [...frames.values()];
  frames.clear();
  for (const callback of pending) callback(now);
}

function reveal(initial = "") {
  const source = ref(initial);
  const scope = effectScope();
  const shown = scope.run(() => useStreamingReveal(() => source.value))!;
  return { source, shown, scope };
}

beforeEach(() => {
  frames = new Map();
  frameId = 0;
  now = 0;
  vi.stubGlobal("requestAnimationFrame", (callback: FrameRequestCallback) => {
    frames.set(++frameId, callback);
    return frameId;
  });
  vi.stubGlobal("cancelAnimationFrame", (id: number) => frames.delete(id));
  vi.spyOn(performance, "now").mockImplementation(() => now);
});

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe("useStreamingReveal", () => {
  it("shows text present on mount at once", () => {
    const { shown } = reveal("hello");
    expect(shown.value).toBe("hello");
    expect(frames.size).toBe(0);
  });

  it("clears a large chunk gradually within the catch-up window", async () => {
    const { source, shown } = reveal();
    source.value = "x".repeat(1000);
    await nextTick();
    advance(100);
    expect(shown.value.length).toBeGreaterThan(0);
    expect(shown.value.length).toBeLessThan(1000);
    advance(100);
    advance(101);
    expect(shown.value).toHaveLength(1000);
    expect(frames.size).toBe(0);
  });

  it("never splits a surrogate pair", async () => {
    const { source, shown } = reveal();
    source.value = "a😀";
    await nextTick();
    advance(25);
    expect(shown.value).toBe("a");
    advance(25);
    expect(shown.value).toBe("a");
    advance(25);
    expect(shown.value).toBe("a😀");
  });

  it("shows rewritten and cleared drafts immediately", async () => {
    const { source, shown } = reveal("first answer");
    source.value = "second";
    await nextTick();
    expect(shown.value).toBe("second");
    source.value = "second chunk";
    await nextTick();
    source.value = "";
    await nextTick();
    expect(shown.value).toBe("");
    expect(frames.size).toBe(0);
  });

  it("stops scheduling frames when its scope ends", async () => {
    const { source, scope } = reveal();
    source.value = "streaming";
    await nextTick();
    expect(frames.size).toBe(1);
    scope.stop();
    expect(frames.size).toBe(0);
  });
});
