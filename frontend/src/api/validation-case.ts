import type { BaseResourceVO, IdResponse, PageResponse } from "~/api/types";
import { del, get, post, put } from "./http";

export interface PublishCheck {
  blockers: PublishIssue[];
  warnings: PublishIssue[];
}

export interface PublishIssue {
  code: string;
  resource_id?: string;
  message: string;
}

export interface ValidationRunSummary {
  total: number;
  pass: number;
  fail: number;
  error: number;
  total_duration_ms: number;
  failures: {
    case_id: string;
    case_name: string;
    status: string;
    message?: string;
    duration_ms: number;
  }[];
}

export function getSubjectPublishCheck(id: string, signal?: AbortSignal): Promise<PublishCheck> {
  return get<PublishCheck>(`/v1/subjects/${id}/publish-check`, undefined, signal);
}

export function runSubjectValidations(
  id: string,
  signal?: AbortSignal,
): Promise<ValidationRunSummary> {
  return post<ValidationRunSummary>(
    `/v1/subjects/${id}/validation-cases/run`,
    undefined,
    signal,
    120000,
  );
}

export interface ValidationCaseVO extends BaseResourceVO {
  subject_id: string;
  metric_id: string;
  baseline_metric_id?: string;
  question: string;
  arguments?: Record<string, unknown>;
  dimensions?: string[];
  assertion_type?: string;
  expected_value?: string;
  absolute_tolerance?: string;
  relative_tolerance?: string;
  owner?: string;
  enabled?: boolean;
  last_status?: "PASS" | "FAIL" | "ERROR" | string;
  last_message?: string;
  last_run_at?: string;
  last_duration_ms?: number;
  last_metric_revision?: number;
  last_baseline_metric_revision?: number;
  last_evidence?: Record<string, unknown>;
  /** The last result predates the current metric, baseline metric or relations and needs a rerun. */
  stale?: boolean;
}

export interface ValidationCasePayload {
  name: string;
  description?: string;
  metric_id?: string;
  baseline_metric_id?: string;
  question?: string;
  arguments?: Record<string, unknown>;
  dimensions?: string[];
  assertion_type?: string;
  /** A row count or a decimal target for a single-row numeric metric result. */
  expected_value?: string;
  /** Nonnegative difference in metric units; defaults to zero. The larger of the two allowances applies. */
  absolute_tolerance?: string;
  /** Nonnegative fraction of the absolute expected value (0.01 is 1%); defaults to zero. */
  relative_tolerance?: string;
  owner?: string;
  enabled?: boolean;
}

export function listValidationCases(
  subjectId: string,
  page = 1,
  size = 20,
  signal?: AbortSignal,
): Promise<PageResponse<ValidationCaseVO>> {
  return get<PageResponse<ValidationCaseVO>>(
    `/v1/subjects/${encodeURIComponent(subjectId)}/validation-cases`,
    { page, size },
    signal,
  );
}

export function getValidationCase(id: string, signal?: AbortSignal): Promise<ValidationCaseVO> {
  return get<ValidationCaseVO>(`/v1/validation-cases/${encodeURIComponent(id)}`, undefined, signal);
}

export function createValidationCase(
  subjectId: string,
  body: ValidationCasePayload,
  signal?: AbortSignal,
): Promise<IdResponse> {
  return post<IdResponse, ValidationCasePayload>(
    `/v1/subjects/${encodeURIComponent(subjectId)}/validation-cases`,
    body,
    signal,
  );
}

export function updateValidationCase(
  id: string,
  body: ValidationCasePayload,
  signal?: AbortSignal,
): Promise<IdResponse> {
  return put<IdResponse, ValidationCasePayload>(
    `/v1/validation-cases/${encodeURIComponent(id)}`,
    body,
    signal,
  );
}

export function runValidationCase(id: string, signal?: AbortSignal): Promise<ValidationCaseVO> {
  return post<ValidationCaseVO>(
    `/v1/validation-cases/${encodeURIComponent(id)}/run`,
    undefined,
    signal,
  );
}

export function deleteValidationCase(id: string, signal?: AbortSignal): Promise<IdResponse> {
  return del<IdResponse>(`/v1/validation-cases/${encodeURIComponent(id)}`, undefined, signal);
}
