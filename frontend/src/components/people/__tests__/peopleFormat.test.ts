import { describe, expect, it } from "vitest";
import {
  describeSubjectSources,
  displayPersonName,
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
});
