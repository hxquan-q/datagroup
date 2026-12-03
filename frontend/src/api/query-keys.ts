export const datasourceKeys = {
  all: ["datasources"] as const,
  lists: () => [...datasourceKeys.all, "list"] as const,
  list: (page: number, size: number, keyword: string) =>
    [...datasourceKeys.lists(), { page, size, keyword }] as const,
  detail: (id: string) => [...datasourceKeys.all, "detail", id] as const,
};

export const tableInfoKeys = {
  list: (datasourceId: string) => [...datasourceKeys.detail(datasourceId), "tables"] as const,
  table: (datasourceId: string, tableId: string) =>
    [...tableInfoKeys.list(datasourceId), tableId] as const,
  columns: (datasourceId: string, tableId: string) =>
    [...tableInfoKeys.table(datasourceId, tableId), "columns"] as const,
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

export const relationColumnKeys = {
  all: ["relation-columns"] as const,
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
  subject: (subjectId: string) => [...ontologyKeys.all, subjectId] as const,
  concepts: (subjectId: string) => [...ontologyKeys.subject(subjectId), "concepts"] as const,
  relations: (subjectId: string) => [...ontologyKeys.subject(subjectId), "relations"] as const,
  tables: (subjectId: string) => [...ontologyKeys.subject(subjectId), "tables"] as const,
  joins: (subjectId: string) => [...ontologyKeys.subject(subjectId), "joins"] as const,
};

export const dashboardKeys = {
  all: ["dashboard"] as const,
  overview: (days: number) => [...dashboardKeys.all, "overview", days] as const,
};

export const mcpServiceKeys = {
  all: ["mcp-services"] as const,
  featured: () => [...mcpServiceKeys.all, "featured"] as const,
};

export const assistantChatKeys = {
  all: ["assistant-chat"] as const,
  histories: (userId?: string) => [...assistantChatKeys.all, userId, "history"] as const,
  history: (userId: string | undefined, keyword: string) =>
    [...assistantChatKeys.histories(userId), keyword] as const,
  services: (userId?: string) => [...assistantChatKeys.all, userId, "services"] as const,
  capabilities: (userId?: string, scope = "chat") =>
    [...assistantChatKeys.all, userId, "capabilities", scope] as const,
};
