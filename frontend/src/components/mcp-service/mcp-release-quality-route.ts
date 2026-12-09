import type { LocationQuery } from "vue-router";

export const MCP_RELEASE_QUALITY_ANCHOR = "#mcp-release-preflight";
const checkedId = (value: unknown): value is string =>
  typeof value === "string" && /^[a-zA-Z0-9_-]{1,128}$/.test(value);

/** Forward only from a previously verified service scope; no origin URL is accepted. */
export function scopedQualityLocation(
  serviceId: string,
  subjectId: string,
  query: LocationQuery,
  verifiedCase?: { id: string },
) {
  return {
    path: `/subjects/${encodeURIComponent(subjectId)}/validation`,
    query: {
      ...query,
      case_q: undefined,
      case_status: undefined,
      case_page: undefined,
      case_size: undefined,
      case_selected: verifiedCase?.id,
      quality_from: "mcp-release",
      mcp_release_service: serviceId,
      mcp_release_subject: subjectId,
    },
  };
}

/** Return within the same app and same subject scope, never to a supplied URL. */
export function returnToMcpRelease(subjectId: string, query: LocationQuery) {
  if (
    query.quality_from !== "mcp-release" ||
    query.mcp_release_subject !== subjectId ||
    !checkedId(query.mcp_release_service)
  )
    return;
  const service = query.mcp_release_service;
  const context = { ...query };
  for (const key of [
    "quality_from",
    "mcp_release_service",
    "case_q",
    "case_status",
    "case_page",
    "case_size",
    "case_selected",
    "quality_metric",
  ])
    delete context[key];
  return {
    path: `/mcp-services/${encodeURIComponent(service)}/version`,
    query: context,
    hash: MCP_RELEASE_QUALITY_ANCHOR,
  };
}
