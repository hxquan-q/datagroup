import type { AdminAuditLogVO, AuditAction, AuditTargetType } from "~/api/people";

type Translate = (key: string, params?: Record<string, unknown>) => string;

export const AUDIT_ACTION_OPTIONS: AuditAction[] = [
  "CREATE",
  "UPDATE",
  "DELETE",
  "ENABLE",
  "DISABLE",
  "TEST_CONNECTION",
  "EXPORT",
  "ROTATE_ACCESS_KEY",
  "RESET_PASSWORD",
  "CHANGE_PASSWORD",
];

export interface AuditFormatOptions {
  /** Display names of user groups keyed by group ID; unknown IDs stay as stored. */
  groupNames?: ReadonlyMap<string, string>;
}

type Snapshot =
  | { kind: "none" }
  | { kind: "object"; value: Record<string, unknown> }
  | { kind: "text"; value: string };

function parseSnapshot(raw?: string | null): Snapshot {
  if (raw == null || raw === "") return { kind: "none" };
  try {
    const parsed: unknown = JSON.parse(raw);
    if (parsed !== null && typeof parsed === "object" && !Array.isArray(parsed)) {
      return { kind: "object", value: parsed as Record<string, unknown> };
    }
    return { kind: "text", value: typeof parsed === "string" ? parsed : JSON.stringify(parsed) };
  } catch {
    return { kind: "text", value: raw };
  }
}

function isBlank(value: unknown): boolean {
  return value == null || value === "" || (Array.isArray(value) && value.length === 0);
}

function sameValue(left: unknown, right: unknown): boolean {
  if (left === undefined && right === undefined) return true;
  return JSON.stringify(left) === JSON.stringify(right);
}

function fieldLabel(key: string, targetType: AuditTargetType, t: Translate): string {
  switch (key) {
    case "name":
      return targetType === "USER"
        ? t("people.audit.fields.loginName")
        : t("people.audit.fields.name");
    case "display_name":
      return t("people.fields.name");
    case "role":
      return t("people.fields.role");
    case "status":
      return t("people.fields.status");
    case "org":
      return t("people.fields.org");
    case "dept":
      return t("people.fields.dept");
    case "group_ids":
      return t("people.fields.groups");
    case "user_id":
      return t("people.audit.fields.userId");
    case "user_name":
      return t("people.audit.fields.loginName");
    case "schema":
      return t("people.audit.fields.schema");
    case "table":
      return t("people.audit.fields.table");
    case "attributes":
      return t("people.audit.fields.attributes");
    case "description":
      return t("common.description");
    case "type":
      return t("people.audit.fields.type");
    case "default_schema":
      return t("people.audit.fields.defaultSchema");
    case "principal_type":
      return t("people.audit.fields.principalType");
    case "principal_id":
      return t("people.audit.fields.principalId");
    case "permission":
      return t("people.audit.fields.permission");
    case "enabled":
      return t("people.audit.fields.enabled");
    case "predicate":
      return t("people.audit.fields.predicate");
    case "attribute_keys":
      return t("people.audit.fields.attributeKeys");
    case "key":
      return t("people.audit.fields.key");
    case "must_change_password":
      return t("people.audit.fields.mustChangePassword");
    case "api_keys_revoked":
      return t("people.audit.fields.apiKeysRevoked");
    case "success":
      return t("people.audit.fields.success");
    case "value":
      return t("people.audit.fields.value");
    default:
      return key;
  }
}

function valueText(key: string, value: unknown, t: Translate, options: AuditFormatOptions): string {
  if (value == null || value === "") return t("people.audit.empty");
  if (typeof value === "boolean") {
    return value ? t("people.audit.yes") : t("people.audit.no");
  }
  if (Array.isArray(value)) {
    if (!value.length) return t("people.audit.empty");
    return value.map((item) => valueText(key, item, t, options)).join("、");
  }
  if (typeof value === "object") return JSON.stringify(value);
  const text = String(value);
  if (key === "role" && (text === "ADMIN" || text === "USER")) return t(`people.role.${text}`);
  if (key === "status" && (text === "ACTIVE" || text === "DISABLED")) {
    return t(`people.status.${text}`);
  }
  if (key === "principal_type" && (text === "USER" || text === "GROUP")) {
    return t(`people.audit.principalType.${text}`);
  }
  if (key === "principal_id" && text === "ALL_USERS") return t("people.detail.sourceAllUsers");
  if (key === "group_ids" || key === "principal_id") {
    const groupName = options.groupNames?.get(text);
    if (groupName) return groupName;
  }
  if (key === "permission") {
    if (text === "VIEW") return t("people.audit.permissionView");
    if (text === "EDIT") return t("people.audit.permissionEdit");
  }
  return text;
}

/** Builds the one-line change summary shown in the audit log list from old and new JSON snapshots. */
export function summarizeAuditChange(
  log: Pick<AdminAuditLogVO, "target_type" | "action" | "old_value" | "new_value">,
  t: Translate,
  options: AuditFormatOptions = {},
): string {
  const before = parseSnapshot(log.old_value);
  const after = parseSnapshot(log.new_value);
  if (before.kind === "none" && after.kind === "none") return "";
  if (before.kind === "text" || after.kind === "text") {
    const left = before.kind === "text" ? before.value : log.old_value || "";
    const right = after.kind === "text" ? after.value : log.new_value || "";
    if (left && right && left !== right) return `${left} → ${right}`;
    return right || left;
  }
  const oldObject = before.kind === "object" ? before.value : {};
  const newObject = after.kind === "object" ? after.value : {};
  const diffMode = before.kind === "object" && after.kind === "object";
  const keys = [...new Set([...Object.keys(oldObject), ...Object.keys(newObject)])];
  const parts: string[] = [];
  for (const key of keys) {
    const oldValue = oldObject[key];
    const newValue = newObject[key];
    if (diffMode) {
      if (sameValue(oldValue, newValue)) continue;
      if (isBlank(oldValue) && isBlank(newValue)) continue;
      parts.push(
        `${fieldLabel(key, log.target_type, t)}：${valueText(key, oldValue, t, options)} → ${valueText(key, newValue, t, options)}`,
      );
    } else {
      const present = before.kind === "object" ? oldValue : newValue;
      if (isBlank(present)) continue;
      parts.push(`${fieldLabel(key, log.target_type, t)}：${valueText(key, present, t, options)}`);
    }
  }
  return parts.join("；");
}
