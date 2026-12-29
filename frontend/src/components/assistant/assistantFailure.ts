import { ApiError, normalizeError } from "~/api/http";

/** Why a turn ended without an answer, as a key below `assistantChat`. */
export type TurnFailure =
  | "failure.timeout"
  | "failure.permission"
  | "failure.model"
  | "failure.service"
  | "failure.network"
  | "notConfigured"
  | "busyElsewhere"
  | "stopped"
  | "turnFailed";

const CODE_FAILURES = new Map<string | undefined, TurnFailure>([
  ["SM011", "failure.model"],
  ["SM012", "notConfigured"],
  ["MS001", "failure.service"],
  ["MS017", "failure.service"],
  ["MS025", "failure.service"],
  ["MS026", "failure.service"],
  ["MS030", "failure.permission"],
]);
const STATUS_FAILURES = new Map<number, TurnFailure>([
  [403, "failure.permission"],
  [409, "busyElsewhere"],
]);

/** `started` tells whether the server had accepted the turn before the request failed. */
export function turnFailure(error: unknown, started: boolean): TurnFailure {
  const { kind, code, status } = normalizeError(error);
  // A turn stopped at its deadline is identified by its status, whatever code comes with it.
  if (kind === "timeout" || status === 504) return "failure.timeout";
  if (kind === "http")
    return CODE_FAILURES.get(code) ?? STATUS_FAILURES.get(status) ?? "turnFailed";
  // The client only aborts by itself when no attempt starts in time or the whole turn runs too long.
  if (kind === "canceled") return started ? "failure.timeout" : "failure.network";
  // A connection lost while the stream is read surfaces as the TypeError of the body reader.
  const connectionLost = error instanceof ApiError && error.raw instanceof TypeError;
  return kind === "network" || connectionLost ? "failure.network" : "turnFailed";
}

const TOOL_REASONS = {
  permission: [
    "PERMISSION_DENIED",
    "MS_QUERY_PERMISSION_DENIED",
    "ROW_PERMISSION_DENIED",
    "ROW_POLICY_ENFORCEMENT_FAILED",
    "ROW_POLICY_WRITE_UNSUPPORTED",
    "USER_IDENTITY_REQUIRED",
    "USER_RESTRICTED_DATA",
  ],
  sensitive: ["SENSITIVE_COLUMN"],
  joinRepeats: ["JOIN_REPEATS_VALUES"],
  notFound: [
    "COLUMN_UNRESOLVED",
    "ENTITY_NOT_FOUND",
    "DS_TABLE_NOT_FOUND",
    "DS_COLUMN_NOT_FOUND",
    "SM_METRIC_COLUMN_MISSING",
  ],
  sourceUnavailable: [
    "DATA_SOURCE_UNAVAILABLE",
    "DATA_SOURCE_NOT_FOUND",
    "DS_NOT_FOUND",
    "DS_CONNECTION_FAILED",
    "DS_HOST_UNRESOLVED",
    "DS_CONNECT_REFUSED",
    "DS_CONNECT_TIMEOUT",
    "DS_AUTH_FAILED",
    "DS_DATABASE_NOT_FOUND",
    "DS_ACCESS_DENIED",
    "DS_TLS_FAILED",
    "DS_DRIVER_MISSING",
    "DS_SESSION_FAILED",
  ],
  tooLarge: ["SCAN_LIMIT_EXCEEDED", "DS_DESCRIBE_TIMEOUT"],
  limit: ["QUERY_LIMIT_REACHED"],
} as const;

export type ToolFailureReason = keyof typeof TOOL_REASONS | "general";

const REASON_BY_CODE = new Map<string, ToolFailureReason>(
  Object.entries(TOOL_REASONS).flatMap(([reason, codes]) =>
    codes.map((code) => [code, reason as ToolFailureReason] as const),
  ),
);

/** Groups a backend error name into a reason a reader understands; unknown names stay general. */
export function toolFailureReason(code: string | null | undefined): ToolFailureReason {
  return REASON_BY_CODE.get(code ?? "") ?? "general";
}
