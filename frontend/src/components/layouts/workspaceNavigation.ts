export interface NavigationEntry {
  path: string;
  key: "askData" | "overview" | "dataSources" | "subjects" | "mcpServices" | "people" | "settings";
  /** Destinations visible only to administrators; omitted from the regular-user sidebar. */
  admin?: true;
}

export interface WorkspaceNavigationGroup {
  key: string;
  /** Caption key for the group label, or null for a sidebar group without a caption. */
  labelKey: string | null;
  entries: readonly NavigationEntry[];
}

export const workspaceNavigation: ReadonlyArray<{
  key: string;
  entries: readonly NavigationEntry[];
}> = [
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
      { path: "/datasources", key: "dataSources", admin: true },
      { path: "/subjects", key: "subjects" },
    ],
  },
  { key: "delivery", entries: [{ path: "/mcp-services", key: "mcpServices" }] },
  { key: "manage", entries: [{ path: "/people", key: "people", admin: true }] },
];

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

/** Sidebar groups for an account role; regular users get one uncaptioned group of non-admin entries. */
export function visibleWorkspaceNavigation(
  isAdmin: boolean,
): ReadonlyArray<WorkspaceNavigationGroup> {
  if (isAdmin) {
    return workspaceNavigation.map((group) => ({
      key: group.key,
      labelKey: `layout.side.groups.${group.key}`,
      entries: group.entries,
    }));
  }
  return [
    {
      key: "regular",
      labelKey: null,
      entries: workspaceNavigation.flatMap((group) =>
        group.entries.filter((entry) => !entry.admin),
      ),
    },
  ];
}

/** Sidebar or header label key for an entry under the account role. */
export function workspaceEntryLabelKey(entry: { key: string }, isAdmin: boolean): string {
  if (!isAdmin && entry.key === "subjects") return "layout.side.askableSubjects";
  return `layout.side.${entry.key}`;
}
