import type { AssistantContext, AssistantSource } from "~/api/assistantChat";

export function assistantPage(
  path: string,
  params: Record<string, string | string[]>,
): {
  kind: "subject" | "service" | "datasource" | "table" | "general";
  context?: AssistantContext;
} {
  const id = typeof params.id === "string" ? params.id : undefined;
  if (!id) return { kind: "general" };
  if (path.startsWith("/subjects/")) return { kind: "subject", context: { subject_id: id } };
  if (path.startsWith("/mcp-services/"))
    return { kind: "service", context: { mcp_service_id: id } };
  if (path.startsWith("/datasources/")) {
    if (typeof params.tableId === "string") {
      return { kind: "table", context: { datasource_id: id, table_id: params.tableId } };
    }
    return { kind: "datasource", context: { datasource_id: id } };
  }
  return { kind: "general" };
}

export function assistantSourcePath(source: AssistantSource) {
  const subject = `/subjects/${encodeURIComponent(source.subject_id)}`;
  const tab = source.kind === "metric" ? "metrics" : source.kind === "term" ? "terms" : undefined;
  return tab ? `${subject}/${tab}` : subject;
}

export function subjectTab(path: string, query: unknown) {
  const tab = path.split("/").filter(Boolean)[2];
  if (tab === "metrics" || tab === "terms") return tab;
  return query === "tables" || query === "relations" || query === "validation" ? query : "basic";
}
