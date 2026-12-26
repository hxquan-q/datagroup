import { describe, expect, it } from "vitest";
import zh from "~/locales/zh";
import { summarizeAuditChange } from "../auditFormat";

function flatten(messages: Record<string, unknown>, prefix = ""): Record<string, string> {
  const flat: Record<string, string> = {};
  for (const [key, value] of Object.entries(messages)) {
    const path = prefix ? `${prefix}.${key}` : key;
    if (value && typeof value === "object" && !Array.isArray(value)) {
      Object.assign(flat, flatten(value as Record<string, unknown>, path));
    } else {
      flat[path] = String(value);
    }
  }
  return flat;
}

const flat = flatten(zh as Record<string, unknown>);
const translate = (key: string, params?: Record<string, unknown>) => {
  const template = flat[key] ?? key;
  if (!params) return template;
  return template.replaceAll(/\{(\w+)\}/g, (_, name: string) =>
    params[name] === undefined ? `{${name}}` : String(params[name]),
  );
};

function userLog(oldValue: string | null, newValue: string | null, action = "UPDATE") {
  return {
    target_type: "USER" as const,
    action: action as "UPDATE" | "CREATE" | "RESET_PASSWORD",
    old_value: oldValue,
    new_value: newValue,
  };
}

describe("audit change summary", () => {
  it("lists only changed fields of a user update with readable values", () => {
    const before = JSON.stringify({
      name: "zhangsan",
      display_name: "张三",
      role: "USER",
      status: "ACTIVE",
      org: "一厂",
      dept: "行政部",
      group_ids: ["g1"],
    });
    const after = JSON.stringify({
      name: "zhangsan",
      display_name: "张三",
      role: "ADMIN",
      status: "ACTIVE",
      org: "一厂",
      dept: "采购部",
      group_ids: ["g1", "g2"],
    });

    expect(summarizeAuditChange(userLog(before, after), translate)).toBe(
      "角色：用户 → 管理员；部门：行政部 → 采购部；用户组：g1 → g1、g2",
    );
  });

  it("shows the populated fields of a new snapshot and skips blanks", () => {
    const created = JSON.stringify({
      name: "zhangsan",
      display_name: "张三",
      role: "USER",
      status: "ACTIVE",
      org: null,
      dept: "采购部",
      group_ids: [],
    });

    expect(summarizeAuditChange(userLog(null, created, "CREATE"), translate)).toBe(
      "登录名：zhangsan；姓名：张三；角色：用户；状态：正常；部门：采购部",
    );
  });

  it("describes password reset flags", () => {
    const reset = JSON.stringify({ must_change_password: true, api_keys_revoked: true });
    expect(summarizeAuditChange(userLog(null, reset, "RESET_PASSWORD"), translate)).toBe(
      "须改密：是；删除密钥：是",
    );
  });

  it("labels member, row-policy and grant snapshots", () => {
    const member = {
      target_type: "USER_GROUP_MEMBER" as const,
      action: "CREATE" as const,
      old_value: null,
      new_value: JSON.stringify({ user_id: "u1", user_name: "zhangsan" }),
    };
    expect(summarizeAuditChange(member, translate)).toBe("人员 ID：u1；登录名：zhangsan");

    const rowPolicy = {
      target_type: "ROW_POLICY" as const,
      action: "CREATE" as const,
      old_value: null,
      new_value: JSON.stringify({
        schema: "sales",
        table: "orders",
        attributes: ["region"],
        enabled: true,
      }),
    };
    expect(summarizeAuditChange(rowPolicy, translate)).toBe(
      "Schema：sales；表：orders；属性：region；启用：是",
    );
  });

  it("shows group names for group IDs and keeps unknown group IDs", () => {
    const groupNames = new Map([
      ["g1", "质量组"],
      ["ALL_USERS", "全员"],
    ]);
    const grant = {
      target_type: "SUBJECT_GRANT" as const,
      action: "CREATE" as const,
      old_value: null,
      new_value: JSON.stringify({
        principal_type: "GROUP",
        principal_id: "ALL_USERS",
        permission: "VIEW",
      }),
    };
    expect(summarizeAuditChange(grant, translate, { groupNames })).toBe(
      "对象类型：用户组；对象：全员；权限：可问数",
    );

    const created = JSON.stringify({
      name: "zhangsan",
      display_name: "张三",
      role: "USER",
      status: "ACTIVE",
      group_ids: ["g1", "ALL_USERS"],
    });
    expect(summarizeAuditChange(userLog(null, created, "CREATE"), translate, { groupNames })).toBe(
      "登录名：zhangsan；姓名：张三；角色：用户；状态：正常；用户组：质量组、全员",
    );

    const deletedGroup = userLog(null, JSON.stringify({ group_ids: ["g-gone"] }), "CREATE");
    expect(summarizeAuditChange(deletedGroup, translate, { groupNames })).toBe("用户组：g-gone");
  });

  it("falls back to readable text for non-JSON snapshots and empty changes", () => {
    expect(summarizeAuditChange(userLog("old text", "new text"), translate)).toBe(
      "old text → new text",
    );
    expect(summarizeAuditChange(userLog("raw note", null), translate)).toBe("raw note");
    expect(summarizeAuditChange(userLog(null, null), translate)).toBe("");
    expect(
      summarizeAuditChange(
        userLog(JSON.stringify({ status: "ACTIVE" }), JSON.stringify({ status: "ACTIVE" })),
        translate,
      ),
    ).toBe("");
  });
});
