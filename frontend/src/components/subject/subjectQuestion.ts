import type { LocationQuery } from "vue-router";
import { getMetric } from "~/api/metric";
import { getTermDetail } from "~/api/subject";

type SubjectQuestion = { kind: "metric" | "term"; id: string };
type SubjectEntry =
  | { subject: string; item?: SubjectQuestion; invalid?: false }
  | { subject?: string; item?: never; invalid: true };

export function subjectQuestionLink(subject: string, kind: SubjectQuestion["kind"], id: string) {
  return { path: "/chat", query: { subject, [kind]: id } };
}

export function readSubjectEntry(query: LocationQuery): SubjectEntry | undefined {
  const { subject, metric, term, service } = query;
  if (subject === undefined && metric === undefined && term === undefined) return;
  if (typeof subject !== "string" || !subject.trim()) return { invalid: true };
  if (service !== undefined || (metric !== undefined && term !== undefined))
    return { subject, invalid: true };
  if (metric === undefined && term === undefined) return { subject };
  const kind = metric !== undefined ? "metric" : "term";
  const id = query[kind];
  if (typeof id !== "string" || !id.trim()) return { subject, invalid: true };
  return { subject, item: { kind, id } };
}

/** Return only the current name and code of an item that belongs to the linked subject. */
export async function loadQuestionItem(
  subjectId: string,
  target: SubjectQuestion,
  signal: AbortSignal,
) {
  const item =
    target.kind === "metric"
      ? await getMetric(target.id, signal)
      : await getTermDetail(target.id, signal);
  if (item.subject_id !== subjectId || item.id !== target.id) return null;
  return "code" in item
    ? { kind: "metric" as const, name: item.name, code: item.code }
    : { kind: "term" as const, name: item.name };
}
