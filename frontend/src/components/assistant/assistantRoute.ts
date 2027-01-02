import type { AssistantContext, AssistantSource } from "~/api/assistantChat";

export function assistantPage(
  path: string,
  params: Record<string, string | string[]>,
  query: Record<string, unknown> = {},
): {
  kind: "subject" | "service" | "datasource" | "table" | "general";
  context?: AssistantContext;
} {
  const id = typeof params.id === "string" ? params.id : undefined;
  if (!id) return { kind: "general" };
  if (path.startsWith("/subjects/")) {
    const metricId =
      path.split("/")[3] === "metrics" && typeof query.metric === "string" && query.metric
        ? query.metric
        : undefined;
    return {
      kind: "subject",
      context: { subject_id: id, ...(metricId ? { metric_id: metricId } : {}) },
    };
  }
  if (path.startsWith("/mcp-services/"))
    return { kind: "service", context: { mcp_service_id: id } };
  if (path.startsWith("/datasources/")) {
    const tableId = path.split("/")[3] === "tables" ? query.table : undefined;
    if (typeof tableId === "string" && tableId) {
      return { kind: "table", context: { datasource_id: id, table_id: tableId } };
    }
    return { kind: "datasource", context: { datasource_id: id } };
  }
  return { kind: "general" };
}

export function assistantSourcePath(source: AssistantSource) {
  const subject = `/subjects/${encodeURIComponent(source.subject_id)}`;
  if (source.kind === "metric") return `${subject}/metrics?metric=${encodeURIComponent(source.id)}`;
  if (source.kind === "term") return `${subject}/terms?term=${encodeURIComponent(source.id)}`;
  return subject;
}

export function subjectTab(path: string, query: unknown) {
  const tab = path.split("/").filter(Boolean)[2];
  if (tab === "metrics" || tab === "terms") return tab;
  return query === "tables" || query === "relations" || query === "validation" ? query : "basic";
}
