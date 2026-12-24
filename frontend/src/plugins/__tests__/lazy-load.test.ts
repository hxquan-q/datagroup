import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { createApp, effectScope } from "vue";
import { createMemoryHistory, createRouter } from "vue-router";

vi.mock("vue-sonner", () => ({ toast: { error: vi.fn() } }));

import { toast } from "vue-sonner";
import { setupLazyLoadRecovery, useTabWork } from "../lazy-load";

const page = { render: () => null };
const assign = vi.fn();
const reload = vi.fn();
const fetchEntry = vi.fn();

/** Fails like a built lazy import: the event carries the same error the import rejects with. */
function failLoad(): Error {
  const error = new TypeError("Failed to fetch dynamically imported module");
  window.dispatchEvent(Object.assign(new Event("vite:preloadError"), { payload: error }));
  return error;
}

function setup() {
  const app = createApp(page);
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: "/tables", component: page },
      { path: "/terms", component: page },
      { path: "/slow", component: () => new Promise<never>(() => {}) },
      { path: "/metrics", component: () => Promise.reject(failLoad()) },
      {
        path: "/broken",
        component: page,
        beforeEnter: () => {
          throw new Error("guard failed");
        },
      },
    ],
  });
  setupLazyLoadRecovery(app, router);
  return { app, router };
}

beforeEach(() => {
  vi.stubGlobal("window", Object.assign(new EventTarget(), { location: { assign, reload } }));
  vi.stubGlobal("fetch", fetchEntry.mockResolvedValue({ ok: true }));
  vi.spyOn(console, "error").mockImplementation(() => {});
});

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
  vi.clearAllMocks();
});

describe("setupLazyLoadRecovery", () => {
  it("opens the target page from the server when its script is gone", async () => {
    const { router } = setup();
    await router.push("/tables");

    await router.push("/metrics?q=1").catch(() => {});

    await vi.waitFor(() => expect(assign).toHaveBeenCalledWith("/metrics?q=1"));
    expect(fetchEntry).toHaveBeenCalledWith("/index.html", { cache: "no-store" });
    expect(toast.error).not.toHaveBeenCalled();
  });

  it.each([
    ["is unreachable", () => fetchEntry.mockRejectedValue(new TypeError("offline"))],
    ["is restarting", () => fetchEntry.mockResolvedValue({ ok: false })],
  ])("keeps the current page and reports the network when the server %s", async (_, fail) => {
    const { router } = setup();
    await router.push("/tables");
    fail();

    await router.push("/metrics").catch(() => {});

    await vi.waitFor(() =>
      expect(toast.error).toHaveBeenCalledWith("error.network", expect.any(Object)),
    );
    expect(assign).not.toHaveBeenCalled();
    expect(router.currentRoute.value.path).toBe("/tables");
  });

  it("asks for a refresh instead of reloading in a loop when the first page fails", async () => {
    const { router } = setup();

    await router.push("/metrics").catch(() => {});

    await vi.waitFor(() =>
      expect(toast.error).toHaveBeenCalledWith("error.pageLoadFailed", expect.any(Object)),
    );
    expect(assign).not.toHaveBeenCalled();
    expect(reload).not.toHaveBeenCalled();
  });

  it("asks before opening the target when the tab holds unsent work", async () => {
    const { router } = setup();
    await router.push("/tables");
    let unsent = true;
    const scope = effectScope();
    scope.run(() => useTabWork(() => unsent));

    await router.push("/metrics").catch(() => {});

    await vi.waitFor(() => expect(toast.error).toHaveBeenCalledOnce());
    const [message, options] = vi.mocked(toast.error).mock.calls[0];
    expect(message).toBe("error.pageLoadFailed");
    expect(options?.description).toBe("error.refreshClearsInput");
    expect(assign).not.toHaveBeenCalled();
    const refresh = (options?.action as { onClick: () => void }).onClick;
    refresh();
    expect(assign).toHaveBeenCalledWith("/metrics");

    await router.push("/terms");
    refresh();
    expect(reload).toHaveBeenCalledOnce();

    assign.mockClear();
    unsent = false;
    await router.push("/metrics").catch(() => {});
    await vi.waitFor(() => expect(assign).toHaveBeenCalledWith("/metrics"));
    scope.stop();
  });

  it("recovers once when Vue reports the same failed navigation again", async () => {
    const { app, router } = setup();
    await router.push("/tables");

    await router.push("/metrics").catch((error) => app.config.errorHandler?.(error, null, ""));

    await vi.waitFor(() => expect(assign).toHaveBeenCalledOnce());
    expect(fetchEntry).toHaveBeenCalledOnce();
    expect(toast.error).not.toHaveBeenCalled();
  });

  it.each(["/terms", "/slow"])(
    "leaves a failed navigation once the user asked for %s instead",
    async (next) => {
      const { router } = setup();
      await router.push("/tables");
      let answer: (response: { ok: boolean }) => void = () => {};
      fetchEntry.mockReturnValue(new Promise((resolve) => (answer = resolve)));

      await router.push("/metrics").catch(() => {});
      void router.push(next);
      await new Promise((resolve) => setTimeout(resolve));
      answer({ ok: true });
      await new Promise((resolve) => setTimeout(resolve));

      expect(assign).not.toHaveBeenCalled();
      expect(toast.error).not.toHaveBeenCalled();
    },
  );

  it("still opens the target after the current page updated its own query", async () => {
    const { router } = setup();
    await router.push("/tables");
    let answer: (response: { ok: boolean }) => void = () => {};
    fetchEntry.mockReturnValue(new Promise((resolve) => (answer = resolve)));

    await router.push("/metrics").catch(() => {});
    await router.replace("/tables?page=2");
    answer({ ok: true });

    await vi.waitFor(() => expect(assign).toHaveBeenCalledWith("/metrics"));
  });

  it("offers a refresh when a component inside the page cannot be loaded", async () => {
    const { app } = setup();

    app.config.errorHandler?.(failLoad(), null, "");

    await vi.waitFor(() => expect(toast.error).toHaveBeenCalledOnce());
    const [message, options] = vi.mocked(toast.error).mock.calls[0];
    expect(message).toBe("error.pageLoadFailed");
    expect(assign).not.toHaveBeenCalled();
    (options?.action as { onClick: () => void }).onClick();
    expect(reload).toHaveBeenCalledOnce();
  });

  it("only logs errors that are not failed loads", async () => {
    const { app, router } = setup();
    await router.push("/tables");

    await router.push("/broken").catch(() => {});
    app.config.errorHandler?.(new Error("render failed"), null, "");

    expect(console.error).toHaveBeenCalledTimes(2);
    expect(fetchEntry).not.toHaveBeenCalled();
    expect(toast.error).not.toHaveBeenCalled();
  });
});
