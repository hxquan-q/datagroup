import { describe, expect, it } from "vitest";
import type { UserDepartmentCountVO } from "~/api/people";
import {
  buildDepartmentTree,
  collectDepartmentOptions,
  departmentFilterFromQuery,
  departmentFilterKey,
  departmentFilterParams,
  departmentFilterQuery,
  filterDepartmentTree,
  sumDepartmentCount,
  type DepartmentFilter,
} from "../departmentTree";

const ALL_VARIANTS: DepartmentFilter[] = [
  { kind: "all" },
  { kind: "unassignedOrg" },
  { kind: "unassignedOrgNoDept" },
  { kind: "org", org: "一厂" },
  { kind: "orgUnassignedDept", org: "一厂" },
  { kind: "unassignedOrgDept", dept: "质量部" },
  { kind: "dept", org: "一厂", dept: "质量部" },
];

describe("department tree model", () => {
  it("groups disjoint buckets into sorted org groups and child depts whose counts sum to total", () => {
    const rows: UserDepartmentCountVO[] = [
      { org: "二厂", dept: "仓储部", user_count: 2 },
      { org: "一厂", dept: "质量部", user_count: 3 },
      { org: "一厂", dept: null, user_count: 1 },
      { org: null, dept: null, user_count: 2 },
      { org: "一厂", dept: "生产部", user_count: 4 },
      { org: null, dept: "仓储部", user_count: 5 },
      { org: "二厂", dept: "质量部", user_count: 6 },
    ];

    const tree = buildDepartmentTree(rows);

    expect(tree.map((group) => [group.kind, group.label, group.count])).toEqual([
      ["org", "一厂", 8],
      ["org", "二厂", 8],
      ["unassignedOrg", "", 7],
    ]);
    expect(tree.map((group) => group.filter)).toEqual([
      { kind: "org", org: "一厂" },
      { kind: "org", org: "二厂" },
      { kind: "unassignedOrg" },
    ]);
    expect(tree[0]?.children.map((child) => [child.kind, child.label, child.count])).toEqual([
      ["dept", "生产部", 4],
      ["dept", "质量部", 3],
      ["orgUnassignedDept", "", 1],
    ]);
    expect(tree[0]?.children.map((child) => child.filter)).toEqual([
      { kind: "dept", org: "一厂", dept: "生产部" },
      { kind: "dept", org: "一厂", dept: "质量部" },
      { kind: "orgUnassignedDept", org: "一厂" },
    ]);
    expect(tree.reduce((sum, group) => sum + group.count, 0)).toBe(23);
    expect(sumDepartmentCount(rows)).toBe(23);
  });

  it("partitions every group into child buckets including unassigned-dept buckets", () => {
    const rows: UserDepartmentCountVO[] = [
      { org: null, dept: null, user_count: 2 },
      { org: null, dept: "仓储部", user_count: 3 },
      { org: "一厂", dept: "质量部", user_count: 4 },
      { org: "一厂", dept: null, user_count: 1 },
    ];

    const tree = buildDepartmentTree(rows);

    for (const group of tree) {
      expect(group.children.reduce((sum, child) => sum + child.count, 0)).toBe(group.count);
    }
    const group = tree[tree.length - 1]!;
    expect(group.kind).toBe("unassignedOrg");
    expect(group.count).toBe(5);
    expect(group.filter).toEqual({ kind: "unassignedOrg" });
    expect(group.children.map((child) => child.kind)).toEqual([
      "unassignedOrgDept",
      "unassignedOrgNoDept",
    ]);
    expect(group.children[0]).toMatchObject({
      kind: "unassignedOrgDept",
      label: "仓储部",
      count: 3,
      filter: { kind: "unassignedOrgDept", dept: "仓储部" },
    });
    expect(group.children[1]).toMatchObject({
      kind: "unassignedOrgNoDept",
      count: 2,
      filter: { kind: "unassignedOrgNoDept" },
    });
    const noDeptOnly = buildDepartmentTree([{ org: null, dept: null, user_count: 4 }]);
    expect(noDeptOnly).toHaveLength(1);
    expect(noDeptOnly[0]?.count).toBe(4);
    expect(noDeptOnly[0]?.children).toHaveLength(1);
    expect(noDeptOnly[0]?.children[0]?.filter).toEqual({ kind: "unassignedOrgNoDept" });
  });

  it("sorts codepoint A-Z, puts trailing unassigned buckets last, skips empty buckets and trims blanks", () => {
    const rows: UserDepartmentCountVO[] = [
      { org: "Beta", dept: "b", user_count: 1 },
      { org: "Alpha", dept: "b", user_count: 1 },
      { org: "Alpha", dept: "a", user_count: 0 },
      { org: "Alpha", dept: null, user_count: 3 },
      { org: "Alpha", dept: "c", user_count: 2 },
      { org: "   ", dept: "", user_count: 3 },
      { org: "EmptyOrg", dept: null, user_count: 0 },
    ];

    const tree = buildDepartmentTree(rows);

    expect(tree.map((group) => group.label)).toEqual(["Alpha", "Beta", ""]);
    expect(tree[0]?.children.map((child) => child.kind)).toEqual([
      "dept",
      "dept",
      "orgUnassignedDept",
    ]);
    expect(tree[0]?.children.map((child) => child.label)).toEqual(["b", "c", ""]);
    expect(tree[2]?.kind).toBe("unassignedOrg");
    expect(buildDepartmentTree([])).toEqual([]);
    expect(sumDepartmentCount([])).toBe(0);
  });

  it("merges duplicate bucket entries before summing counts", () => {
    const tree = buildDepartmentTree([
      { org: "一厂", dept: "质量部", user_count: 2 },
      { org: "一厂", dept: "质量部", user_count: 3 },
    ]);
    expect(tree[0]?.count).toBe(5);
    expect(tree[0]?.children).toHaveLength(1);
    expect(tree[0]?.children[0]?.count).toBe(5);
  });
});

describe("department filter params and query", () => {
  it("maps every variant to exact listUsers query params", () => {
    expect(departmentFilterParams({ kind: "all" })).toEqual({});
    expect(departmentFilterParams({ kind: "unassignedOrg" })).toEqual({ unassigned_org: true });
    expect(departmentFilterParams({ kind: "unassignedOrgNoDept" })).toEqual({
      unassigned_org: true,
      unassigned_dept: true,
    });
    expect(departmentFilterParams({ kind: "org", org: "一厂" })).toEqual({ org: "一厂" });
    expect(departmentFilterParams({ kind: "orgUnassignedDept", org: "一厂" })).toEqual({
      org: "一厂",
      unassigned_dept: true,
    });
    expect(departmentFilterParams({ kind: "unassignedOrgDept", dept: "质量部" })).toEqual({
      unassigned_org: true,
      dept: "质量部",
    });
    expect(departmentFilterParams({ kind: "dept", org: "一厂", dept: "质量部" })).toEqual({
      org: "一厂",
      dept: "质量部",
    });
  });

  it("round-trips every DepartmentFilter variant through params and route query", () => {
    for (const filter of ALL_VARIANTS) {
      expect(departmentFilterFromQuery(departmentFilterParams(filter))).toEqual(filter);
      expect(departmentFilterFromQuery(departmentFilterQuery(filter))).toEqual(filter);
    }
    expect(departmentFilterQuery({ kind: "orgUnassignedDept", org: "一厂" })).toEqual({
      org: "一厂",
      unassigned_dept: "true",
    });
    expect(departmentFilterQuery({ kind: "all" })).toEqual({});
    const special: DepartmentFilter = {
      kind: "dept",
      org: "North: Plant 1",
      dept: "Quality & Test",
    };
    expect(departmentFilterFromQuery(departmentFilterParams(special))).toEqual(special);
    expect(departmentFilterFromQuery(departmentFilterQuery(special))).toEqual(special);
  });

  it("parses string, string array and boolean query values with deterministic priority", () => {
    expect(
      departmentFilterFromQuery({
        org: "一厂",
        dept: "质量部",
        unassigned_org: true,
        unassigned_dept: "true",
      }),
    ).toEqual({ kind: "unassignedOrgDept", dept: "质量部" });
    expect(departmentFilterFromQuery({ org: "一厂", unassigned_org: "true" })).toEqual({
      kind: "unassignedOrg",
    });
    expect(
      departmentFilterFromQuery({ org: "一厂", dept: "质量部", unassigned_dept: "true" }),
    ).toEqual({ kind: "dept", org: "一厂", dept: "质量部" });
    expect(departmentFilterFromQuery({ org: "一厂", unassigned_dept: true })).toEqual({
      kind: "orgUnassignedDept",
      org: "一厂",
    });
    expect(
      departmentFilterFromQuery({ org: ["", " 一厂 ", "二厂"], unassigned_dept: ["true"] }),
    ).toEqual({ kind: "orgUnassignedDept", org: "一厂" });
    expect(
      departmentFilterFromQuery({ dept: ["质量部", "生产部"], unassigned_org: ["true"] }),
    ).toEqual({ kind: "unassignedOrgDept", dept: "质量部" });
  });

  it("falls back to all for empty, malformed or orphan unassigned_dept query values", () => {
    expect(departmentFilterFromQuery({})).toEqual({ kind: "all" });
    expect(departmentFilterFromQuery({ org: "  ", dept: null, unassigned_org: "false" })).toEqual({
      kind: "all",
    });
    expect(departmentFilterFromQuery({ unassigned_dept: "true" })).toEqual({ kind: "all" });
    expect(departmentFilterFromQuery({ dept: "质量部" })).toEqual({ kind: "all" });
  });

  it("produces stable collision-free keys for every variant", () => {
    const keys = ALL_VARIANTS.map(departmentFilterKey);
    expect(new Set(keys).size).toBe(ALL_VARIANTS.length);
    expect(departmentFilterKey({ kind: "org", org: "a:unassigned-dept" })).not.toBe(
      departmentFilterKey({ kind: "orgUnassignedDept", org: "a" }),
    );
    expect(departmentFilterKey({ kind: "dept", org: "a", dept: "b" })).toBe(
      departmentFilterKey({ kind: "dept", org: "a", dept: "b" }),
    );
  });
});

describe("department tree search and form options", () => {
  const tree = buildDepartmentTree([
    { org: "Alpha", dept: "Quality", user_count: 2 },
    { org: "Alpha", dept: null, user_count: 1 },
    { org: "Beta", dept: "Warehouse", user_count: 3 },
    { org: null, dept: "Logistics", user_count: 4 },
  ]);

  it("keeps all children when a group label matches case-insensitively", () => {
    const result = filterDepartmentTree(tree, "alpha");
    expect(result).toHaveLength(1);
    expect(result[0]?.children).toHaveLength(2);
  });

  it("keeps only matching children and omits groups without matching children", () => {
    const result = filterDepartmentTree(tree, "WARE");
    expect(result).toHaveLength(1);
    expect(result[0]?.label).toBe("Beta");
    expect(result[0]?.children.map((child) => child.label)).toEqual(["Warehouse"]);
    expect(filterDepartmentTree(tree, "missing")).toEqual([]);
    expect(filterDepartmentTree(tree, "  ")).toEqual(tree);
  });

  it("matches localized labels for unassigned groups and children when provided", () => {
    expect(filterDepartmentTree(tree, "未分配组织", { unassignedOrg: "未分配组织" })).toEqual([
      tree[2],
    ]);
    const deptResult = filterDepartmentTree(tree, "未分配部门", { unassignedDept: "未分配部门" });
    expect(deptResult).toHaveLength(1);
    expect(deptResult[0]?.label).toBe("Alpha");
    expect(deptResult[0]?.children.map((child) => child.kind)).toEqual(["orgUnassignedDept"]);
  });

  it("collects sorted unique trimmed org and dept options and ignores blanks", () => {
    expect(
      collectDepartmentOptions([
        { org: " 一厂 ", dept: "质量部", user_count: 1 },
        { org: "一厂", dept: "质量部", user_count: 2 },
        { org: "二厂", dept: "仓储部", user_count: 1 },
        { org: null, dept: "", user_count: 3 },
        { org: "   ", dept: null, user_count: 2 },
      ]),
    ).toEqual({ orgs: ["一厂", "二厂"], depts: ["仓储部", "质量部"] });
    expect(collectDepartmentOptions([])).toEqual({ orgs: [], depts: [] });
  });
});
