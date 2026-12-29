import type { UserDepartmentCountVO } from "~/api/people";

/** Tree selection of the people directory; each variant names exactly one set of accounts. */
export type DepartmentFilter =
  | { kind: "all" }
  | { kind: "unassignedOrg" }
  | { kind: "unassignedOrgNoDept" }
  | { kind: "org"; org: string }
  | { kind: "orgUnassignedDept"; org: string }
  | { kind: "unassignedOrgDept"; dept: string }
  | { kind: "dept"; org: string; dept: string };

export interface DepartmentTreeChildNode {
  key: string;
  /** `dept` and `unassignedOrgDept` carry a dept label; unassigned-dept variants localize by kind. */
  kind: "dept" | "orgUnassignedDept" | "unassignedOrgDept" | "unassignedOrgNoDept";
  label: string;
  count: number;
  filter: DepartmentFilter;
}

export interface DepartmentTreeGroupNode {
  key: string;
  /** `org` carries its org name in `label`; `unassignedOrg` leaves `label` empty for localization. */
  kind: "org" | "unassignedOrg";
  label: string;
  count: number;
  filter: DepartmentFilter;
  children: DepartmentTreeChildNode[];
}

export type DepartmentFilterParams = {
  org?: string;
  dept?: string;
  unassigned_org?: boolean;
  unassigned_dept?: boolean;
};

interface Bucket {
  org: string | null;
  dept: string | null;
  count: number;
}

function nonBlank(value: string | null | undefined): string | null {
  return typeof value === "string" && value.trim() ? value : null;
}

/** Codepoint order matches backend A-Z bucket ordering independent of browser locale. */
function compareText(left: string, right: string): number {
  return left < right ? -1 : left > right ? 1 : 0;
}

/**
 * Builds two-level org -> dept filter nodes from disjoint `(org, dept)` buckets.
 * Child buckets of every group partition the group's accounts, so child counts sum to the group count.
 */
export function buildDepartmentTree(
  rows: readonly UserDepartmentCountVO[],
): DepartmentTreeGroupNode[] {
  const buckets = new Map<string, Bucket>();
  for (const row of rows) {
    const org = nonBlank(row.org);
    const dept = nonBlank(row.dept);
    const bucketKey = JSON.stringify([org, dept]);
    const existing = buckets.get(bucketKey);
    if (existing) existing.count += row.user_count;
    else buckets.set(bucketKey, { org, dept, count: row.user_count });
  }

  const byOrg = new Map<string | null, Bucket[]>();
  for (const bucket of buckets.values()) {
    if (bucket.count <= 0) continue;
    const list = byOrg.get(bucket.org) ?? [];
    list.push(bucket);
    byOrg.set(bucket.org, list);
  }

  const namedOrgs = [...byOrg.entries()]
    .filter((entry): entry is [string, Bucket[]] => entry[0] !== null)
    .sort(([left], [right]) => compareText(left, right));
  const groups: DepartmentTreeGroupNode[] = [];

  for (const [org, orgBuckets] of namedOrgs) {
    const named = orgBuckets
      .filter((bucket): bucket is Bucket & { dept: string } => bucket.dept !== null)
      .sort((left, right) => compareText(left.dept, right.dept));
    const children: DepartmentTreeChildNode[] = named.map((bucket) => {
      const filter: DepartmentFilter = { kind: "dept", org, dept: bucket.dept };
      return {
        key: departmentFilterKey(filter),
        kind: "dept",
        label: bucket.dept,
        count: bucket.count,
        filter,
      };
    });
    const noDept = orgBuckets.find((bucket) => bucket.dept === null);
    if (noDept) {
      const filter: DepartmentFilter = { kind: "orgUnassignedDept", org };
      children.push({
        key: departmentFilterKey(filter),
        kind: "orgUnassignedDept",
        label: "",
        count: noDept.count,
        filter,
      });
    }
    const filter: DepartmentFilter = { kind: "org", org };
    groups.push({
      key: departmentFilterKey(filter),
      kind: "org",
      label: org,
      count: orgBuckets.reduce((sum, bucket) => sum + bucket.count, 0),
      filter,
      children,
    });
  }

  const unassigned = byOrg.get(null);
  if (unassigned?.length) {
    const named = unassigned
      .filter((bucket): bucket is Bucket & { dept: string } => bucket.dept !== null)
      .sort((left, right) => compareText(left.dept, right.dept));
    const filter: DepartmentFilter = { kind: "unassignedOrg" };
    const children: DepartmentTreeChildNode[] = named.map((bucket) => {
      const childFilter: DepartmentFilter = { kind: "unassignedOrgDept", dept: bucket.dept };
      return {
        key: departmentFilterKey(childFilter),
        kind: "unassignedOrgDept",
        label: bucket.dept,
        count: bucket.count,
        filter: childFilter,
      };
    });
    const noDept = unassigned.find((bucket) => bucket.dept === null);
    if (noDept) {
      const childFilter: DepartmentFilter = { kind: "unassignedOrgNoDept" };
      children.push({
        key: departmentFilterKey(childFilter),
        kind: "unassignedOrgNoDept",
        label: "",
        count: noDept.count,
        filter: childFilter,
      });
    }
    groups.push({
      key: departmentFilterKey(filter),
      kind: "unassignedOrg",
      label: "",
      count: unassigned.reduce((sum, bucket) => sum + bucket.count, 0),
      filter,
      children,
    });
  }

  return groups;
}

export function departmentFilterKey(filter: DepartmentFilter): string {
  switch (filter.kind) {
    case "all":
      return "all";
    case "unassignedOrg":
      return "unassigned-org";
    case "unassignedOrgNoDept":
      return "unassigned-org:no-dept";
    case "org":
      return `org:${encodeURIComponent(filter.org)}`;
    case "orgUnassignedDept":
      return `org:${encodeURIComponent(filter.org)}:unassigned-dept`;
    case "unassignedOrgDept":
      return `unassigned-org:dept:${encodeURIComponent(filter.dept)}`;
    case "dept":
      return `org:${encodeURIComponent(filter.org)}:dept:${encodeURIComponent(filter.dept)}`;
  }
}

export function departmentFilterParams(filter: DepartmentFilter): DepartmentFilterParams {
  switch (filter.kind) {
    case "all":
      return {};
    case "unassignedOrg":
      return { unassigned_org: true };
    case "unassignedOrgNoDept":
      return { unassigned_org: true, unassigned_dept: true };
    case "org":
      return { org: filter.org };
    case "orgUnassignedDept":
      return { org: filter.org, unassigned_dept: true };
    case "unassignedOrgDept":
      return { unassigned_org: true, dept: filter.dept };
    case "dept":
      return { org: filter.org, dept: filter.dept };
  }
}

/** String-only route query map matching `departmentFilterParams` for `router.push`. */
export function departmentFilterQuery(filter: DepartmentFilter): Record<string, string> {
  const params = departmentFilterParams(filter);
  const query: Record<string, string> = {};
  if (params.org !== undefined) query.org = params.org;
  if (params.dept !== undefined) query.dept = params.dept;
  if (params.unassigned_org) query.unassigned_org = "true";
  if (params.unassigned_dept) query.unassigned_dept = "true";
  return query;
}

function singleText(value: unknown): string {
  const list = Array.isArray(value) ? value : [value];
  for (const item of list) {
    if (typeof item === "string" && item.trim()) return item.trim();
  }
  return "";
}

function isTrue(value: unknown): boolean {
  const list = Array.isArray(value) ? value : [value];
  return list.some((item) => item === true || item === "true");
}

/**
 * Parses route query values into a tree selection.
 *
 * `unassigned_dept=true` without an `org` or `unassigned_org` scope maps to `{ kind: "all" }`;
 * every variant produced by `departmentFilterParams` round-trips back to itself.
 */
export function departmentFilterFromQuery(query: Record<string, unknown>): DepartmentFilter {
  const org = singleText(query.org);
  const dept = singleText(query.dept);
  const unassignedOrg = isTrue(query.unassigned_org);
  const unassignedDept = isTrue(query.unassigned_dept);

  if (unassignedOrg && dept) return { kind: "unassignedOrgDept", dept };
  if (unassignedOrg && unassignedDept) return { kind: "unassignedOrgNoDept" };
  if (unassignedOrg) return { kind: "unassignedOrg" };
  if (org && dept) return { kind: "dept", org, dept };
  if (org && unassignedDept) return { kind: "orgUnassignedDept", org };
  if (org) return { kind: "org", org };
  return { kind: "all" };
}

export function filterDepartmentTree(
  tree: readonly DepartmentTreeGroupNode[],
  keyword: string,
  labels: { unassignedOrg?: string; unassignedDept?: string } = {},
): DepartmentTreeGroupNode[] {
  const term = keyword.trim().toLowerCase();
  if (!term) return tree.slice();

  const result: DepartmentTreeGroupNode[] = [];
  for (const group of tree) {
    const groupText = group.kind === "unassignedOrg" ? (labels.unassignedOrg ?? "") : group.label;
    if (groupText && groupText.toLowerCase().includes(term)) {
      result.push(group);
      continue;
    }
    const children = group.children.filter((child) => {
      const text =
        child.kind === "orgUnassignedDept" || child.kind === "unassignedOrgNoDept"
          ? (labels.unassignedDept ?? "")
          : child.label;
      return Boolean(text) && text.toLowerCase().includes(term);
    });
    if (children.length) result.push({ ...group, children });
  }
  return result;
}

/** Sorted unique non-blank org and dept values for SearchSelect options in user forms. */
export function collectDepartmentOptions(rows: readonly UserDepartmentCountVO[]): {
  orgs: string[];
  depts: string[];
} {
  const orgs = new Set<string>();
  const depts = new Set<string>();
  for (const row of rows) {
    const org = nonBlank(row.org);
    const dept = nonBlank(row.dept);
    if (org) orgs.add(org.trim());
    if (dept) depts.add(dept.trim());
  }
  return {
    orgs: [...orgs].sort(compareText),
    depts: [...depts].sort(compareText),
  };
}

/** Total account count across disjoint department buckets, for the all-people node. */
export function sumDepartmentCount(rows: readonly UserDepartmentCountVO[]): number {
  return rows.reduce((sum, row) => sum + row.user_count, 0);
}
