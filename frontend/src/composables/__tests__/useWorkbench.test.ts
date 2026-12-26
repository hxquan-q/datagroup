import { describe, expect, it } from "vitest";
import type { McpServiceDiffVO, McpServiceVO } from "~/api/mcp-service";
import type { SubjectVO } from "~/api/subject";
import { buildAttentionItems } from "../useWorkbench";

const subject = { id: "s1", name: "Quality" } as SubjectVO;
const issue = (code: string) => ({ code, message: code });

describe("workbench attention items", () => {
  it("lists never-run validations apart from failing and stale ones", () => {
    const items = buildAttentionItems({
      counts: null,
      syncStates: [],
      serviceStates: [],
      subjectChecks: [
        {
          subject,
          check: {
            blockers: [
              issue("VALIDATION_FAILED"),
              issue("VALIDATION_NOT_RUN"),
              issue("VALIDATION_NOT_RUN"),
              issue("VALIDATION_STALE"),
              issue("DANGLING_RELATION"),
            ],
            warnings: [],
          },
        },
      ],
    });
    expect(items.map(({ kind, count }) => ({ kind, count }))).toEqual([
      { kind: "validationFailed", count: 1 },
      { kind: "validationNotRun", count: 2 },
      { kind: "validationStale", count: 1 },
      { kind: "publishBlocked", count: 1 },
    ]);
  });

  it("orders failing validations before stale ones and stale ones by count descending", () => {
    const check = (codes: string[]) => ({ blockers: codes.map(issue), warnings: [] });
    const subjectCheck = (id: string, codes: string[]) => ({
      subject: { id, name: id } as SubjectVO,
      check: check(codes),
    });
    const items = buildAttentionItems({
      counts: null,
      syncStates: [],
      serviceStates: [],
      subjectChecks: [
        subjectCheck("stale-low", ["VALIDATION_STALE"]),
        subjectCheck("failing", ["VALIDATION_STALE", "VALIDATION_FAILED", "VALIDATION_STALE"]),
        subjectCheck(
          "stale-high",
          Array.from({ length: 5 }, () => "VALIDATION_STALE"),
        ),
        subjectCheck(
          "stale-mid",
          Array.from({ length: 3 }, () => "VALIDATION_STALE"),
        ),
      ],
    });
    expect(items.map(({ kind, name, count }) => ({ kind, name, count }))).toEqual([
      { kind: "validationFailed", name: "failing", count: 1 },
      { kind: "validationStale", name: "stale-high", count: 5 },
      { kind: "validationStale", name: "stale-mid", count: 3 },
      { kind: "validationStale", name: "failing", count: 2 },
      { kind: "validationStale", name: "stale-low", count: 1 },
    ]);
  });

  it("does not report a disabled service's draft as waiting behind a live version", () => {
    const diff = {
      has_changes: true,
      changes: [{ object_type: "BASIC_INFO", object_name: "pub", action: "MODIFIED" }],
    } as McpServiceDiffVO;
    const service = (status: string) =>
      ({ id: status, name: status, status, active_version_number: 2 }) as McpServiceVO;
    const items = buildAttentionItems({
      counts: null,
      syncStates: [],
      subjectChecks: [],
      serviceStates: [
        { service: service("PUBLISHED"), diff, latest: null },
        { service: service("DISABLED"), diff, latest: null },
      ],
    });
    expect(items.map(({ kind, key }) => ({ kind, key }))).toEqual([
      { kind: "serviceDraft", key: "draft-PUBLISHED" },
    ]);
    expect(items[0]).not.toHaveProperty("version");
    expect(items[0]).not.toHaveProperty("count");
  });
});
