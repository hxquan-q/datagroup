import type { BaseResourceVO, IdResponse, PageResponse } from "~/api/types";
import { del, get, post, put } from "./http";

export interface MetricDimension {
  name: string;
  schema?: string;
  table_name?: string;
  tableName?: string;
  column: string;
  description?: string;
}

export interface MetricJoinPath {
  dimension: string;
  steps: MetricJoinStep[];
}

export interface MetricJoinStep {
  table_relation_id?: string;
  relation_name?: string;
  from_concept?: string;
  to_concept?: string;
  fact_schema?: string;
  fact_table: string;
  fact_column: string;
  dimension_schema?: string;
  dimension_table: string;
  dimension_column: string;
  /** Declared relationship cardinality, not a guarantee of physical key uniqueness. */
  cardinality?: string;
}

export interface MetricJoinPlan {
  join_paths: MetricJoinPath[];
  join_rejections: {
    dimension: string;
    code:
      | "MISSING_ONE_HOP"
      | "AMBIGUOUS_ONE_HOP"
      | "FAN_OUT"
      | "INVALID_JOIN_COLUMN"
      | "MISSING_PATH"
      | "AMBIGUOUS_PATH"
      | "UNPROVEN_UNIQUENESS"
      | "UNKNOWN_CARDINALITY"
      | "CARDINALITY_CONFLICT"
      | "SEARCH_LIMIT"
      | "OUT_OF_SCOPE";
    message: string;
    failed_step?: number | null;
    candidates: MetricJoinPath[];
  }[];
}

export function getMetricJoinPlan(id: string) {
  return get<MetricJoinPlan>(`/v1/metrics/${encodeURIComponent(id)}/join-plan`);
}

export interface MetricParameter {
  name: string;
  type?: string;
  required?: boolean;
  default_value?: string;
  defaultValue?: string;
  description?: string;
}

export interface MetricVO extends BaseResourceVO {
  subject_id: string;
  concept_id?: string | null;
  data_source_id: string;
  code: string;
  aliases?: string[];
  owner?: string;
  grain?: string;
  time_field?: string;
  time_zone?: string;
  allowed_dimensions?: string[];
  dimension_mappings?: MetricDimension[];
  measure_expression?: string;
  numerator_expression?: string;
  denominator_expression?: string;
  first_pass_dedup?: FirstPassDedup;
  permission_dimension?: string;
  fact_schema?: string;
  fact_table_name?: string;
  sql_template?: string;
  parameters?: MetricParameter[];
  timeout?: number;
  max_rows?: number;
  revision?: number;
}

export function getMetric(id: string, signal?: AbortSignal) {
  return get<MetricVO>(`/v1/metrics/${encodeURIComponent(id)}`, undefined, signal);
}

export interface FirstPassDedup {
  partition_columns?: string[];
  order_columns?: string[];
  eligibility?: { column: string; value: number; include_null?: boolean }[];
}

export interface MetricPayload {
  code?: string;
  concept_id?: string;
  name: string;
  description?: string;
  aliases?: string[];
  owner?: string;
  /** A MySQL day-grain metric supports day, ISO-week, and month trends; stored week and month grains only support their own grain. */
  grain?: string;
  time_field?: string;
  /** IANA time zone for calendar buckets and offset-free timestamps. DATETIME values are interpreted locally. Defaults to UTC. */
  time_zone?: string;
  allowed_dimensions?: string[];
  dimension_mappings?: MetricDimension[];
  /** Aggregate expression for a structured metric; the fact table and mappings drive joins, filters, and grouping. */
  measure_expression?: string;
  numerator_expression?: string;
  denominator_expression?: string;
  first_pass_dedup?: FirstPassDedup;
  permission_dimension?: string;
  fact_schema?: string;
  fact_table_name?: string;
  sql_template?: string;
  /** Named SQL inputs, optionally typed and required, such as an ISO start date. */
  parameters?: MetricParameter[];
  timeout?: number;
  max_rows?: number;
}

export function listMetrics(
  subjectId: string,
  page = 1,
  size = 20,
  keyword?: string,
  signal?: AbortSignal,
): Promise<PageResponse<MetricVO>> {
  return get<PageResponse<MetricVO>>(
    `/v1/subjects/${encodeURIComponent(subjectId)}/metrics`,
    { page, size, keyword },
    signal,
  );
}

export function createMetric(
  subjectId: string,
  body: MetricPayload,
  signal?: AbortSignal,
): Promise<IdResponse> {
  return post<IdResponse, MetricPayload>(
    `/v1/subjects/${encodeURIComponent(subjectId)}/metrics`,
    body,
    signal,
  );
}

export function updateMetric(
  id: string,
  body: MetricPayload,
  signal?: AbortSignal,
): Promise<IdResponse> {
  return put<IdResponse, MetricPayload>(`/v1/metrics/${encodeURIComponent(id)}`, body, signal);
}

export function deleteMetric(id: string, signal?: AbortSignal): Promise<IdResponse> {
  return del<IdResponse>(`/v1/metrics/${encodeURIComponent(id)}`, undefined, signal);
}
