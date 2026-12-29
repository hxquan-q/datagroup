import { describe, expect, it } from "vitest";
import {
  computeGrantDiff,
  describeSubjectSources,
  displayGroupName,
  displayPersonName,
  filterGrantSubjects,
  loginResultTone,
  loginSourceAddress,
  selfProtection,
  statusTone,
} from "../peopleFormat";

const translate = (key: string, params?: Record<string, unknown>) =>
  params?.name ? `${key}:${String(params.name)}` : key;

describe("people formatting", () => {
  it("prefers the display name and falls back to the login name", () => {
    expect(displayPersonName({ name: "zhangsan", display_name: "张三" })).toBe("张三");
    expect(displayPersonName({ name: "zhangsan", display_name: "  " })).toBe("zhangsan");
    expect(displayPersonName({ name: "zhangsan", display_name: null })).toBe("zhangsan");
  });

  it("shows the built-in all-users group by its display name", () => {
    expect(
      displayGroupName({ id: "ALL_USERS", name: "ALL_USERS", built_in: true }, translate),
    ).toBe("people.detail.sourceAllUsers");
    expect(
      displayGroupName({ id: "ALL_USERS", name: "ALL_USERS", built_in: false }, translate),
    ).toBe("people.detail.sourceAllUsers");
    expect(displayGroupName({ id: "g1", name: "质量部", built_in: false }, translate)).toBe(
      "质量部",
    );
  });

  it("describes personal, group and all-users grant sources", () => {
    expect(
      describeSubjectSources(
        [
          { principal_type: "USER", principal_id: "u1", principal_name: "张三" },
          { principal_type: "GROUP", principal_id: "g1", principal_name: "质量部" },
          { principal_type: "GROUP", principal_id: "ALL_USERS", principal_name: "ALL_USERS" },
        ],
        translate,
      ),
    ).toBe(
      "people.detail.sourcePersonal、people.detail.sourceGroup:质量部、people.detail.sourceAllUsers",
    );
  });

  it("locks role changes and self-disable only for the signed-in account", () => {
    expect(selfProtection("u1", "u1")).toEqual({
      isSelf: true,
      roleLocked: true,
      disableLocked: true,
      reasonKey: "people.detail.selfProtection",
    });
    expect(selfProtection("u2", "u1")).toEqual({
      isSelf: false,
      roleLocked: false,
      disableLocked: false,
      reasonKey: null,
    });
    expect(selfProtection("u2", undefined).disableLocked).toBe(false);
  });

  it("uses client IP with a peer fallback and distinguishes status tones", () => {
    expect(loginSourceAddress({ client_ip: "10.0.0.2", peer_ip: "10.0.0.1" })).toBe("10.0.0.2");
    expect(loginSourceAddress({ client_ip: null, peer_ip: "10.0.0.1" })).toBe("10.0.0.1");
    expect(statusTone("ACTIVE")).toBe("success");
    expect(statusTone("DISABLED")).toBe("neutral");
    expect(loginResultTone("SUCCESS")).toBe("success");
    expect(loginResultTone("LOCKED")).toBe("danger");
    expect(loginResultTone("DISABLED")).toBe("neutral");
  });

  it("computes only additions for grants added to an unchanged baseline", () => {
    expect(computeGrantDiff(["s1"], ["s1", "s2", "s3"])).toEqual({
      grantIds: ["s2", "s3"],
      revokeIds: [],
    });
  });

  it("computes only revocations when selected subjects are removed", () => {
    expect(computeGrantDiff(["s1", "s2", "s3"], ["s2"])).toEqual({
      grantIds: [],
      revokeIds: ["s1", "s3"],
    });
  });

  it("computes mixed additions and revocations from disjoint id sets", () => {
    expect(computeGrantDiff(["s1", "s2"], ["s2", "s3"])).toEqual({
      grantIds: ["s3"],
      revokeIds: ["s1"],
    });
  });

  it("returns an empty diff when selection is unchanged or reordered", () => {
    expect(computeGrantDiff(["s1", "s2"], ["s2", "s1"])).toEqual({
      grantIds: [],
      revokeIds: [],
    });
    expect(computeGrantDiff([], [])).toEqual({ grantIds: [], revokeIds: [] });
  });

  it("deduplicates repeated ids in baseline and selection", () => {
    expect(computeGrantDiff(["s1", "s1", "s2"], ["s2", "s2", "s3", "s3"])).toEqual({
      grantIds: ["s3"],
      revokeIds: ["s1"],
    });
  });

  it("filters grant candidates by saved grants and matches name or datasource search", () => {
    const subjects = [
      { id: "s1", name: "Alpha", datasource_name: "ERP-East" },
      { id: "s2", name: "Beta", datasource_name: "WMS-South" },
      { id: "s3", name: "Gamma" },
    ];
    expect(filterGrantSubjects(subjects, ["s1"], "all", "").map((s) => s.id)).toEqual([
      "s1",
      "s2",
      "s3",
    ]);
    expect(filterGrantSubjects(subjects, ["s1"], "granted", "").map((s) => s.id)).toEqual(["s1"]);
    expect(filterGrantSubjects(subjects, ["s1"], "available", "").map((s) => s.id)).toEqual([
      "s2",
      "s3",
    ]);
    expect(filterGrantSubjects(subjects, [], "available", " wms ").map((s) => s.id)).toEqual([
      "s2",
    ]);
    expect(filterGrantSubjects(subjects, ["s2"], "available", "beta").map((s) => s.id)).toEqual([]);
  });
});
