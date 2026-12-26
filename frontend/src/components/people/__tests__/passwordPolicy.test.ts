import { describe, expect, it } from "vitest";
import { passwordIssue } from "../passwordPolicy";

describe("password policy", () => {
  it("requires a password", () => {
    expect(passwordIssue("")).toBe("required");
    expect(passwordIssue("        ")).toBe("required");
    expect(passwordIssue(" \t\n")).toBe("required");
    expect(passwordIssue(" 1234567")).toBeNull();
  });

  it("counts code points for the minimum length", () => {
    expect(passwordIssue("1234567")).toBe("too_short");
    expect(passwordIssue("12345678")).toBeNull();
    expect(passwordIssue("密码密码密码密码")).toBeNull();
  });

  it("limits the UTF-8 byte length used by BCrypt", () => {
    expect(passwordIssue("密".repeat(24))).toBeNull();
    expect(passwordIssue("密".repeat(25))).toBe("too_long");
    expect(passwordIssue("a".repeat(72))).toBeNull();
    expect(passwordIssue("a".repeat(73))).toBe("too_long");
  });
});
