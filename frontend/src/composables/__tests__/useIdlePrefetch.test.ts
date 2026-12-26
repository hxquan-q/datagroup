import { describe, expect, it, vi } from "vitest";
import { createIdlePrefetch, type IdlePrefetchDeps } from "../useIdlePrefetch";

const ROUTE_PATHS = ["/datasources", "/subjects", "/mcp-services"] as const;

function createHarness(initialLoggedIn = true, admin: boolean | null = true) {
  const state = { loggedIn: initialLoggedIn, admin };
  const loaders = new Map<string, ReturnType<typeof vi.fn>>(
    ROUTE_PATHS.map((path) => [path, vi.fn(async () => ({ default: {} }))]),
  );
  const pendingTasks = new Set<() => void>();
  const schedule = vi.fn((callback: () => void) => {
    pendingTasks.add(callback);
    return callback;
  });
  const cancel = vi.fn((handle: unknown) => {
    pendingTasks.delete(handle as () => void);
  });
  const router = {
    resolve: vi.fn(({ path }: { path: string }) => {
      const loader = loaders.get(path);
      return { matched: [{ components: loader ? { default: loader } : {} }] };
    }),
  };
  const deps: IdlePrefetchDeps = {
    isLoggedIn: () => state.loggedIn,
    isAdmin: () => state.admin,
    router,
    schedule,
    cancel,
  };
  const controller = createIdlePrefetch(deps);

  return {
    controller,
    state,
    loaders,
    schedule,
    cancel,
    runIdleTask() {
      const tasks = [...pendingTasks];
      pendingTasks.clear();
      for (const task of tasks) task();
    },
  };
}

describe("createIdlePrefetch", () => {
  it("does not run a scheduled prefetch after the session is logged out", () => {
    const harness = createHarness(false);

    harness.controller.setLoggedIn(true);
    harness.runIdleTask();

    for (const loader of harness.loaders.values()) {
      expect(loader).not.toHaveBeenCalled();
    }
  });

  it("loads the main directory route bundles from an idle task", () => {
    const harness = createHarness(true);

    harness.controller.setLoggedIn(true);
    harness.runIdleTask();

    for (const path of ROUTE_PATHS) {
      expect(harness.loaders.get(path)).toHaveBeenCalledTimes(1);
    }
  });

  it("ignores route loader failures and continues with the remaining routes", async () => {
    const harness = createHarness(true);
    harness.loaders
      .get("/datasources")!
      .mockImplementation(() => Promise.reject(new Error("chunk load failed")));
    harness.loaders.get("/subjects")!.mockImplementation(() => {
      throw new Error("sync loader failure");
    });

    harness.controller.setLoggedIn(true);
    expect(() => harness.runIdleTask()).not.toThrow();
    await Promise.resolve();
    await Promise.resolve();

    for (const path of ROUTE_PATHS) {
      expect(harness.loaders.get(path)).toHaveBeenCalledTimes(1);
    }
  });

  it("cancels a pending idle task on logout and schedules again after a later login", () => {
    const harness = createHarness(true);

    harness.controller.setLoggedIn(true);
    expect(harness.schedule).toHaveBeenCalledTimes(1);

    harness.controller.setLoggedIn(false);
    harness.state.loggedIn = false;
    expect(harness.cancel).toHaveBeenCalledTimes(1);

    harness.runIdleTask();
    for (const loader of harness.loaders.values()) {
      expect(loader).not.toHaveBeenCalled();
    }

    harness.state.loggedIn = true;
    harness.controller.setLoggedIn(true);
    expect(harness.schedule).toHaveBeenCalledTimes(2);
    harness.runIdleTask();
    for (const path of ROUTE_PATHS) {
      expect(harness.loaders.get(path)).toHaveBeenCalledTimes(1);
    }
  });

  it("prefetches only the shared subject directory for a non-administrator", () => {
    const harness = createHarness(true, false);

    harness.controller.setLoggedIn(true);
    harness.runIdleTask();

    expect(harness.loaders.get("/subjects")).toHaveBeenCalledTimes(1);
    expect(harness.loaders.get("/datasources")).not.toHaveBeenCalled();
    expect(harness.loaders.get("/mcp-services")).not.toHaveBeenCalled();
  });

  it("waits for the account before prefetching administrator routes", () => {
    const harness = createHarness(true, null);

    harness.controller.setLoggedIn(true);
    harness.runIdleTask();
    for (const loader of harness.loaders.values()) {
      expect(loader).not.toHaveBeenCalled();
    }

    harness.state.admin = true;
    harness.controller.setLoggedIn(true);
    expect(harness.schedule).toHaveBeenCalledTimes(2);
    harness.runIdleTask();
    for (const path of ROUTE_PATHS) {
      expect(harness.loaders.get(path)).toHaveBeenCalledTimes(1);
    }
  });

  it("prefetches only the shared subject directory when a deferred account is a regular user", () => {
    const harness = createHarness(true, null);

    harness.controller.setLoggedIn(true);
    harness.runIdleTask();
    for (const loader of harness.loaders.values()) {
      expect(loader).not.toHaveBeenCalled();
    }

    harness.state.admin = false;
    harness.controller.setLoggedIn(true);
    harness.runIdleTask();
    expect(harness.loaders.get("/subjects")).toHaveBeenCalledTimes(1);
    expect(harness.loaders.get("/datasources")).not.toHaveBeenCalled();
    expect(harness.loaders.get("/mcp-services")).not.toHaveBeenCalled();
  });

  it("schedules at most one idle task per login session", () => {
    const harness = createHarness(true);

    harness.controller.setLoggedIn(true);
    harness.controller.setLoggedIn(true);
    expect(harness.schedule).toHaveBeenCalledTimes(1);

    harness.runIdleTask();
    for (const path of ROUTE_PATHS) {
      expect(harness.loaders.get(path)).toHaveBeenCalledTimes(1);
    }

    harness.controller.setLoggedIn(true);
    expect(harness.schedule).toHaveBeenCalledTimes(1);
  });
});
