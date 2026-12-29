import { ElAside, ElConfigProvider, ElScrollbar } from "element-plus";
import { createI18n } from "vue-i18n";
import { createSSRApp, h } from "vue";
import { renderToString } from "vue/server-renderer";
import { createMemoryHistory, createRouter } from "vue-router";
import { describe, expect, it, vi } from "vitest";
import en from "~/locales/en";
import zh from "~/locales/zh";
import BaseSide from "../BaseSide.vue";

const authState = vi.hoisted(() => ({
  isAdmin: false,
  user: { id: "u1", name: "user", role: "USER" } as { id: string; name: string; role: string },
}));

vi.mock("~/stores/auth", () => ({
  useAuthStore: () => authState,
}));

function sidebarLinks(html: string) {
  const anchors = html.match(/<a\b[^>]*>.*?<\/a>/gs) ?? [];
  return anchors
    .filter((anchor) => anchor.includes("sidebar-link"))
    .map((anchor) => ({
      href: anchor.match(/\bhref="([^"]*)"/)?.[1] ?? "",
      text: anchor.replace(/<[^>]+>/g, "").trim(),
      current: anchor.match(/\baria-current="([^"]*)"/)?.[1] ?? null,
    }));
}

async function renderSidebar({
  isAdmin,
  path = "/subjects",
  locale = "zh",
}: {
  isAdmin: boolean;
  path?: string;
  locale?: "zh" | "en";
}) {
  authState.isAdmin = isAdmin;
  authState.user = { id: "u1", name: isAdmin ? "admin" : "user", role: isAdmin ? "ADMIN" : "USER" };
  const i18n = createI18n({ legacy: false, locale, messages: { zh, en } });
  const app = createSSRApp(() =>
    h(ElConfigProvider, { namespace: "ep" }, { default: () => h(BaseSide) }),
  );
  app.use(i18n);
  app.component("ElAside", ElAside);
  app.component("ElScrollbar", ElScrollbar);
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: "/:pathMatch(.*)*", component: { render: () => null } }],
  });
  app.use(router);
  await router.push(path);
  await router.isReady();
  return (await renderToString(app)).replaceAll(/<!--.*?-->/g, "");
}

describe("BaseSide role navigation", () => {
  it("renders only shared links with askable subject copy and no group captions for regular users", async () => {
    const html = await renderSidebar({ isAdmin: false, path: "/subjects" });
    expect(sidebarLinks(html).map(({ href, text }) => ({ href, text }))).toEqual([
      { href: "/chat", text: zh.layout.side.askData },
      { href: "/", text: zh.layout.side.overview },
      { href: "/subjects", text: zh.layout.side.askableSubjects },
      { href: "/mcp-services", text: zh.layout.side.mcpServices },
      { href: "/settings", text: zh.layout.side.settings },
    ]);
    expect(html).not.toContain("sidebar-caption");
    expect(html).not.toContain('role="group"');
    expect(html).not.toContain("is-disabled");
    expect(html).not.toContain('aria-disabled="true"');
    expect(html).not.toContain('href="/datasources"');
    expect(html).not.toContain('href="/people"');
    for (const label of [
      zh.layout.side.subjects,
      zh.layout.side.dataSources,
      zh.layout.side.people,
      zh.layout.side.groups.data,
      zh.layout.side.groups.delivery,
      zh.layout.side.groups.manage,
    ]) {
      expect(html).not.toContain(label);
    }
    expect(sidebarLinks(html)[2].current).toBe("page");
  });

  it("marks a regular user's askable subject link as location on subject detail routes", async () => {
    const html = await renderSidebar({ isAdmin: false, path: "/subjects/quality/metrics" });
    const subject = sidebarLinks(html).find((link) => link.href === "/subjects");
    expect(subject?.text).toBe(zh.layout.side.askableSubjects);
    expect(subject?.current).toBe("location");
  });

  it("renders English askable subject labels for regular users", async () => {
    const html = await renderSidebar({ isAdmin: false, path: "/", locale: "en" });
    expect(sidebarLinks(html).map((link) => link.text)).toEqual([
      en.layout.side.askData,
      en.layout.side.overview,
      en.layout.side.askableSubjects,
      en.layout.side.mcpServices,
      en.layout.side.settings,
    ]);
    expect(html).not.toContain(en.layout.side.subjects);
    expect(html).not.toContain(en.layout.side.groups.data);
  });

  it("renders every admin group, caption and clickable link for administrators", async () => {
    const html = await renderSidebar({ isAdmin: true, path: "/datasources" });
    expect(sidebarLinks(html).map((link) => link.text)).toEqual([
      zh.layout.side.askData,
      zh.layout.side.overview,
      zh.layout.side.dataSources,
      zh.layout.side.subjects,
      zh.layout.side.mcpServices,
      zh.layout.side.people,
      zh.layout.side.settings,
    ]);
    expect(html.match(/sidebar-caption/g)).toHaveLength(4);
    for (const label of [
      zh.layout.side.groups.start,
      zh.layout.side.groups.data,
      zh.layout.side.groups.delivery,
      zh.layout.side.groups.manage,
    ]) {
      expect(html).toContain(label);
    }
    expect(html).toContain('href="/datasources"');
    expect(html).toContain('href="/mcp-services"');
    expect(html).toContain('href="/people"');
    expect(html).not.toContain("is-disabled");
    expect(html).not.toContain('aria-disabled="true"');
    expect(html).not.toContain(zh.layout.side.askableSubjects);
  });
});
