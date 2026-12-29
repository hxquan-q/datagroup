import { describe, expect, it } from "vitest";
import { ApiError } from "~/api/http";
import { toolFailureReason, turnFailure } from "../assistantFailure";

const http = (status: number, code?: string) =>
  new ApiError("http", status, "secret_table refused", { code });

describe("turn failure causes", () => {
  it.each([
    [http(504), "failure.timeout"],
    [http(504, "SM011"), "failure.timeout"],
    [http(403, "PM001"), "failure.permission"],
    [http(403), "failure.permission"],
    [http(403, "MS030"), "failure.permission"],
    [http(502, "SM011"), "failure.model"],
    [http(400, "SM012"), "notConfigured"],
    [http(409, "MS025"), "failure.service"],
    [http(409, "MS026"), "failure.service"],
    [http(404, "MS001"), "failure.service"],
    [http(409, "SM014"), "busyElsewhere"],
    [http(409), "busyElsewhere"],
    [new ApiError("network", 0, "Network Error"), "failure.network"],
    [
      new ApiError("unknown", 0, "network error", { raw: new TypeError("network error") }),
      "failure.network",
    ],
    [http(500, "CM003"), "turnFailed"],
    [new TypeError("bug"), "turnFailed"],
  ])("maps failure %# to its message", (error, expected) => {
    expect(turnFailure(error, true)).toBe(expected);
  });

  it("reads a client-side abort as a time limit only once the turn has started", () => {
    const aborted = new ApiError("canceled", 0, "canceled");
    expect(turnFailure(aborted, true)).toBe("failure.timeout");
    expect(turnFailure(aborted, false)).toBe("failure.network");
  });
});

describe("tool failure reasons", () => {
  it.each([
    ["MS_QUERY_PERMISSION_DENIED", "permission"],
    ["ROW_PERMISSION_DENIED", "permission"],
    ["USER_RESTRICTED_DATA", "permission"],
    ["SENSITIVE_COLUMN", "sensitive"],
    ["JOIN_REPEATS_VALUES", "joinRepeats"],
    ["COLUMN_UNRESOLVED", "notFound"],
    ["ENTITY_NOT_FOUND", "notFound"],
    ["DATA_SOURCE_UNAVAILABLE", "sourceUnavailable"],
    ["DS_CONNECT_REFUSED", "sourceUnavailable"],
    ["SCAN_LIMIT_EXCEEDED", "tooLarge"],
    ["FUTURE_CODE", "general"],
    ["toString", "general"],
    [null, "general"],
    [undefined, "general"],
  ])("maps %s to %s", (code, reason) => {
    expect(toolFailureReason(code)).toBe(reason);
  });
});
