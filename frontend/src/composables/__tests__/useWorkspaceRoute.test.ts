import { createMemoryHistory, createRouter } from "vue-router";
import { describe, expect, it, vi } from "vitest";
import { detailTabPath, guardDetailNavigation, workspaceListLocation } from "../useWorkspaceRoute";

const View = { template: "<router-view />" };

describe("workspace detail navigation", () => {
  it("deep-links to a nested tab and restores the list filter without detail filters", async () => {
    const router = createRouter({
      history: createMemoryHistory(),
      routes: [
        { path: "/subjects", component: View },
        { path: "/subjects/:id", component: View, children: [{ path: "terms", component: View }] },
      ],
    });
    await router.push({
      path: detailTabPath("/subjects/s1", "terms"),
      query: { q: "sales", page: "2", size: "20", terms: "buyer" },
    });
    expect(router.currentRoute.value.matched).toHaveLength(2);
    expect(router.currentRoute.value.params.id).toBe("s1");
    await router.push(workspaceListLocation("/subjects", router.currentRoute.value.query));
    expect(router.currentRoute.value.fullPath).toBe("/subjects?q=sales&page=2&size=20");
    expect(detailTabPath("/subjects/s1", "basic")).toBe("/subjects/s1");
  });

  it("blocks a dirty route change until discard is confirmed and skips query-only changes", async () => {
    const confirm = vi.fn().mockResolvedValueOnce(false).mockResolvedValueOnce(true);
    const from = { path: "/mcp-services/m1" };
    const to = { path: "/mcp-services/m1/scope" };
    expect(await guardDetailNavigation(to, from, true, confirm)).toBe(false);
    expect(await guardDetailNavigation(to, from, true, confirm)).toBe(true);
    expect(guardDetailNavigation(from, from, true, confirm)).toBe(true);
    expect(guardDetailNavigation(to, from, false, confirm)).toBe(true);
    expect(guardDetailNavigation({ path: "/login" }, from, true, confirm)).toBe(true);
    expect(confirm).toHaveBeenCalledTimes(2);
  });
});
