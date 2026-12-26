import { createSSRApp, defineComponent } from "vue";
import { renderToString } from "vue/server-renderer";
import { createMemoryHistory, createRouter } from "vue-router";
import { describe, expect, it, vi } from "vitest";
import {
  detailTabPath,
  guardDetailNavigation,
  useDetailTabs,
  workspaceListLocation,
} from "../useWorkspaceRoute";

const View = { template: "<router-view />" };

async function sectionsAt(path: string) {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: "/mcp-services/:id", component: View },
      { path: "/mcp-services/:id/:tab", component: View },
    ],
  });
  await router.push(path);
  await router.isReady();
  let sections: ReturnType<ReturnType<typeof useDetailTabs>["section"]>[] = [];
  const Probe = defineComponent({
    setup() {
      const { section } = useDetailTabs("/mcp-services", { indexTab: "overview" });
      sections = [
        section("overview", "Overview"),
        section("stats", "Usage"),
        section("version", "Versions"),
      ];
      return () => null;
    },
  });
  const app = createSSRApp(Probe);
  app.use(router);
  await renderToString(app);
  return sections;
}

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

  it("keeps the list filter on every tab while only the usage tab carries the audit view", async () => {
    const [overview, stats, version] = await sectionsAt(
      "/mcp-services/m1/stats?view=audit&q=sales&page=2&size=20",
    );
    expect(overview.to).toEqual({
      path: "/mcp-services/m1",
      query: { q: "sales", page: "2", size: "20" },
    });
    expect(version.to).toEqual({
      path: "/mcp-services/m1/version",
      query: { q: "sales", page: "2", size: "20" },
    });
    expect(stats.to).toEqual({
      path: "/mcp-services/m1/stats",
      query: { view: "audit", q: "sales", page: "2", size: "20" },
    });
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
