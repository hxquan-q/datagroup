export interface NavigationEntry {
  path: string;
  key: "askData" | "overview" | "dataSources" | "subjects" | "mcpServices" | "settings";
}

export const workspaceNavigation = [
  {
    key: "start",
    entries: [
      { path: "/chat", key: "askData" },
      { path: "/", key: "overview" },
    ],
  },
  {
    key: "data",
    entries: [
      { path: "/datasources", key: "dataSources" },
      { path: "/subjects", key: "subjects" },
    ],
  },
  { key: "delivery", entries: [{ path: "/mcp-services", key: "mcpServices" }] },
] as const satisfies ReadonlyArray<{ key: string; entries: readonly NavigationEntry[] }>;

export const settingsNavigation = {
  path: "/settings",
  key: "settings",
} as const satisfies NavigationEntry;

export function workspaceCurrent(path: string, entry: string) {
  if (path === entry || (entry !== "/" && path === `${entry}/`)) return "page";
  if (entry !== "/" && path.startsWith(`${entry}/`)) return "location";
  return undefined;
}

export const activeWorkspaceEntry = (path: string): NavigationEntry | undefined =>
  [
    ...workspaceNavigation.flatMap((group) => [...group.entries] as NavigationEntry[]),
    settingsNavigation,
  ].find((entry) => workspaceCurrent(path, entry.path));
