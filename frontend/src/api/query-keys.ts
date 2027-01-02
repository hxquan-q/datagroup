import type { SimpleCatalogQuery } from "~/utils/catalog-query";
import type { McpDirectoryQuery } from "~/utils/mcp-directory";
import type { McpQaLogQuery } from "./mcp-qa-log";
import type { AdminAuditLogQuery, LoginLogQuery, UserListQuery } from "./people";

export const datasourceKeys = {
  all: ["datasources"] as const,
  lists: () => [...datasourceKeys.all, "list"] as const,
  list: (page: number, size: number, keyword: string) =>
    [...datasourceKeys.lists(), { page, size, keyword }] as const,
  detail: (id: string) => [...datasourceKeys.all, "detail", id] as const,
};

export const metadataSyncKeys = {
  logs: (datasourceId: string) => ["metadata-sync-logs", datasourceId] as const,
  page: (datasourceId: string, page: number, size: number) =>
    [...metadataSyncKeys.logs(datasourceId), page, size] as const,
};

export const tableInfoKeys = {
  list: (datasourceId: string) => [...datasourceKeys.detail(datasourceId), "tables"] as const,
  table: (datasourceId: string, tableId: string) =>
    [...tableInfoKeys.list(datasourceId), tableId] as const,
  columns: (datasourceId: string, tableId: string) =>
    [...tableInfoKeys.table(datasourceId, tableId), "columns"] as const,
};

export const mcpDirectoryKeys = {
  all: ["mcp-directory"] as const,
  list: (filters: McpDirectoryQuery, role: "admin" | "personal") =>
    [...mcpDirectoryKeys.all, filters, role] as const,
};

export const mcpPersonalKeys = {
  detail: (serviceId: string) => ["mcp-personal", serviceId] as const,
};

export const mcpUsageKeys = {
  all: ["mcp-usage"] as const,
  stats: (serviceId: string, days: number) =>
    [...mcpUsageKeys.all, "stats", serviceId, days] as const,
  logs: (
    serviceId: string,
    page: number,
    size: number,
    toolName: string,
    success: boolean | null,
  ) => [...mcpUsageKeys.all, "logs", serviceId, { page, size, toolName, success }] as const,
};

/** Question/answer sessions reported by clients; reads are keyed per service so one refresh reloads them together. */
export const mcpQaLogKeys = {
  all: ["mcp-qa-logs"] as const,
  list: (serviceId: string, query: McpQaLogQuery) =>
    [...mcpQaLogKeys.all, serviceId, query] as const,
};

/** Service key and access policy of one service; key rotation and policy saves replace the entry. */
export const mcpAccessKeys = {
  detail: (serviceId: string) => ["mcp-access", serviceId] as const,
};

/** Reads of the release tab; publish and rollback invalidate the whole prefix. */
export const mcpPromptKeys = {
  list: (serviceId: string) => ["mcp-prompts", serviceId] as const,
};

export const mcpReleaseKeys = {
  all: ["mcp-release"] as const,
  check: (serviceId: string) => [...mcpReleaseKeys.all, "check", serviceId] as const,
  snapshots: (serviceId: string) => [...mcpReleaseKeys.all, "snapshots", serviceId] as const,
};

/** Reads shared by the subject workspace tabs; edits and validation runs invalidate one subject. */
export const subjectKeys = {
  all: ["subject"] as const,
  lists: () => [...subjectKeys.all, "list"] as const,
  list: (filters: SimpleCatalogQuery) => [...subjectKeys.lists(), filters] as const,
  subject: (subjectId: string) => [...subjectKeys.all, subjectId] as const,
  detail: (subjectId: string) => [...subjectKeys.subject(subjectId), "detail"] as const,
  termLists: (subjectId: string) => [...subjectKeys.subject(subjectId), "terms"] as const,
  term: (subjectId: string, termId: string) =>
    [...subjectKeys.termLists(subjectId), "detail", termId] as const,
  terms: (subjectId: string, filters: SimpleCatalogQuery) =>
    [...subjectKeys.termLists(subjectId), filters] as const,
  linkedTableLists: (subjectId: string) =>
    [...subjectKeys.subject(subjectId), "linked-tables"] as const,
  linkedTables: (subjectId: string, filters: SimpleCatalogQuery) =>
    [...subjectKeys.linkedTableLists(subjectId), filters] as const,
  availableTables: (subjectId: string) =>
    [...subjectKeys.subject(subjectId), "available-tables"] as const,
  overview: (subjectId: string, examples: boolean) =>
    [...subjectKeys.subject(subjectId), "overview", examples] as const,
  validations: (subjectId: string) => [...subjectKeys.subject(subjectId), "validations"] as const,
  check: (subjectId: string) => [...subjectKeys.subject(subjectId), "check"] as const,
  services: (subjectId: string) => [...subjectKeys.subject(subjectId), "services"] as const,
  publishedServices: (subjectId: string) =>
    [...subjectKeys.subject(subjectId), "published-services"] as const,
  acls: (subjectId: string) => [...subjectKeys.subject(subjectId), "acls"] as const,
  aclLists: () => ({
    queryKey: subjectKeys.all,
    predicate: ({ queryKey }: { queryKey: readonly unknown[] }) =>
      queryKey[queryKey.length - 1] === "acls",
  }),
  metricLists: (subjectId: string) => [...subjectKeys.subject(subjectId), "metrics"] as const,
  metrics: (subjectId: string, params: { q: string; page: number; size: number }) =>
    [...subjectKeys.metricLists(subjectId), params] as const,
  metric: (subjectId: string, metricId: string) =>
    [...subjectKeys.subject(subjectId), "metric", metricId] as const,
};

export const relationColumnKeys = {
  all: ["relation-columns"] as const,
  lists: () => [...subjectKeys.all, "list"] as const,
  list: (filters: SimpleCatalogQuery) => [...subjectKeys.lists(), filters] as const,
  subject: (subjectId: string) => [...relationColumnKeys.all, subjectId] as const,
  table: (subjectId: string, tableId: string) =>
    [...relationColumnKeys.subject(subjectId), tableId] as const,
  forTable: (tableId: string) => ({
    queryKey: relationColumnKeys.all,
    predicate: ({ queryKey }: { queryKey: readonly unknown[] }) => queryKey[2] === tableId,
  }),
};

export const ontologyKeys = {
  all: ["ontology"] as const,
  lists: () => [...subjectKeys.all, "list"] as const,
  list: (filters: SimpleCatalogQuery) => [...subjectKeys.lists(), filters] as const,
  subject: (subjectId: string) => [...ontologyKeys.all, subjectId] as const,
  concepts: (subjectId: string) => [...ontologyKeys.subject(subjectId), "concepts"] as const,
  relations: (subjectId: string) => [...ontologyKeys.subject(subjectId), "relations"] as const,
  tables: (subjectId: string) => [...ontologyKeys.subject(subjectId), "tables"] as const,
  joins: (subjectId: string) => [...ontologyKeys.subject(subjectId), "joins"] as const,
};

/** The governance workbench reads every list under one prefix so a refresh reloads them together. */
export const workbenchKeys = {
  all: ["workbench"] as const,
  overview: () => [...workbenchKeys.all, "overview"] as const,
  publishedTotal: () => [...workbenchKeys.all, "published-total"] as const,
  services: () => [...workbenchKeys.all, "services"] as const,
  datasources: () => [...workbenchKeys.all, "datasources"] as const,
  subjects: () => [...workbenchKeys.all, "subjects"] as const,
};

/** Employee workbench: the subjects the signed-in account may ask about. */
export const memberWorkbenchKeys = {
  subjects: () => ["member-workbench", "subjects"] as const,
};

export const assistantChatKeys = {
  all: ["assistant-chat"] as const,
  histories: (userId?: string) => [...assistantChatKeys.all, userId, "history"] as const,
  history: (userId: string | undefined, keyword: string) =>
    [...assistantChatKeys.histories(userId), keyword] as const,
  services: (userId?: string, subjectId?: string) =>
    [...assistantChatKeys.all, userId, "services", subjectId] as const,
  capabilities: (userId?: string, scope = "chat") =>
    [...assistantChatKeys.all, userId, "capabilities", scope] as const,
};

/** People and permissions reads; account, group and grant changes invalidate the whole prefix. */
export const peopleKeys = {
  all: ["people"] as const,
  users: () => [...peopleKeys.all, "users"] as const,
  userList: (query: UserListQuery) => [...peopleKeys.users(), "list", query] as const,
  departmentTree: () => [...peopleKeys.users(), "department-tree"] as const,
  userSubjects: (userId: string) => [...peopleKeys.users(), "subjects", userId] as const,
  groups: () => [...peopleKeys.all, "groups"] as const,
  groupList: (keyword: string) => [...peopleKeys.groups(), "list", keyword] as const,
  groupOptions: () => [...peopleKeys.groups(), "options"] as const,
  groupMembers: (groupId: string) => [...peopleKeys.groups(), "members", groupId] as const,
  groupAcls: (groupId: string) => [...peopleKeys.groups(), "acls", groupId] as const,
  userSearch: (keyword: string) => [...peopleKeys.users(), "search", keyword] as const,
  subjectOptions: () => [...peopleKeys.all, "subject-options"] as const,
  loginLogs: (query: LoginLogQuery) => [...peopleKeys.all, "login-logs", query] as const,
  auditLogs: (query: AdminAuditLogQuery) => [...peopleKeys.all, "audit-logs", query] as const,
};
