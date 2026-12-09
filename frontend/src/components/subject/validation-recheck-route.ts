import type { LocationQuery, LocationQueryRaw } from "vue-router";

function validSelection(value: unknown): value is string {
  return typeof value === "string" && Boolean(value.trim()) && value !== "new";
}

export function editMetricFromCheck(
  subjectId: string,
  metricId: string,
  caseId: string,
  query: LocationQuery,
) {
  return {
    path: `/subjects/${encodeURIComponent(subjectId)}/metrics/${encodeURIComponent(metricId)}`,
    query: { ...query, case_selected: caseId, quality_metric: metricId },
  };
}

/** Fixed same-subject destination. Never interpret query input as a return URL. */
export function returnToCheck(
  subjectId: string,
  metricId: string,
  query: LocationQuery,
): { path: string; query: LocationQueryRaw } | undefined {
  if (
    !validSelection(metricId) ||
    query.quality_metric !== metricId ||
    !validSelection(query.case_selected)
  )
    return;

  return {
    path: `/subjects/${encodeURIComponent(subjectId)}/validation`,
    query: metricEditorQuery(query),
  };
}

export function metricEditorQuery(query: LocationQuery): LocationQueryRaw {
  const context = { ...query };
  delete context.quality_metric;
  return context;
}
