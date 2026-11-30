import { describe, expect, it, vi } from "vitest";
import { effectScope, nextTick, ref } from "vue";

vi.mock("@vueuse/core", async () => {
  const { ref } = await import("vue");
  const saved = ref(420);
  return {
    useEventListener: (_type: string, listener: EventListener) => {
      vi.stubGlobal("dockKeydown", listener);
    },
    useLocalStorage: () => saved,
    useMediaQuery: () => ref(false),
    useWindowSize: () => ({ width: ref(1440) }),
  };
});

import {
  clampDockWidth,
  dockWidthLimit,
  isDockShortcut,
  useAssistantDock,
} from "../useAssistantDock";

const key = (value: Partial<KeyboardEvent> = {}) => ({
  key: "k",
  metaKey: false,
  ctrlKey: false,
  altKey: false,
  shiftKey: false,
  repeat: false,
  isComposing: false,
  defaultPrevented: false,
  preventDefault: vi.fn(),
  ...value,
});

describe("assistant dock", () => {
  it("recognizes Cmd+K and Ctrl+K without capturing other key combinations", () => {
    expect(isDockShortcut(key({ ctrlKey: true }))).toBe(true);
    expect(isDockShortcut(key({ metaKey: true, key: "K" }))).toBe(true);
    expect(isDockShortcut(key())).toBe(false);
    for (const mods of [
      { shiftKey: true },
      { altKey: true },
      { repeat: true },
      { isComposing: true },
      { defaultPrevented: true },
    ]) {
      expect(isDockShortcut(key({ ctrlKey: true, ...mods }))).toBe(false);
    }
  });

  it("clamps saved width and limits it on narrower desktops", () => {
    expect(clampDockWidth(NaN)).toBe(420);
    expect(clampDockWidth(320)).toBe(360);
    expect(clampDockWidth(650)).toBe(600);
    expect(clampDockWidth(600, dockWidthLimit(1100))).toBe(460);
  });

  it("toggles by shortcut, retains width, and closes when unavailable", async () => {
    const scope = effectScope();
    const available = ref(true);
    try {
      const dock = scope.run(() => useAssistantDock(available))!;
      const dispatch = Reflect.get(globalThis, "dockKeydown") as (
        event: ReturnType<typeof key>,
      ) => void;
      expect(dock.open.value).toBe(false);
      expect(dock.width.value).toBe(420);
      const shortcut = key({ ctrlKey: true });
      dispatch(shortcut);
      expect(shortcut.preventDefault).toHaveBeenCalledOnce();
      expect(dock.open.value).toBe(true);
      dock.resize(508);
      dispatch(key({ metaKey: true }));
      expect(dock.open.value).toBe(false);
      dock.toggle();
      expect(dock.width.value).toBe(508);
      available.value = false;
      await nextTick();
      expect(dock.open.value).toBe(false);
      dispatch(key({ ctrlKey: true }));
      expect(dock.open.value).toBe(false);
    } finally {
      scope.stop();
      vi.unstubAllGlobals();
    }
  });
});
