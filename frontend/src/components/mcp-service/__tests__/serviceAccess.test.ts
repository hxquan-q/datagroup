import { describe, expect, it } from "vitest";
import { allowlistEntries, isIpEntry, maskServiceKey } from "../serviceAccess";

describe("IP allowlist entries", () => {
  it.each([
    "10.2.3.4",
    "0.0.0.0/0",
    "10.2.0.0/16",
    "192.168.1.20/32",
    "::1",
    "2001:db8::/32",
    "2001:0db8:0000:0000:0000:ff00:0042:8329",
    "fe80::1/128",
    "::ffff:192.168.1.1",
  ])("accepts the address or block %s", (entry) => {
    expect(isIpEntry(entry)).toBe(true);
  });

  it.each([
    "",
    "localhost",
    "example.com",
    "10.2.3",
    "256.1.1.1",
    "10.02.3.4",
    "10.2.3.4/33",
    "10.2.3.4/",
    "10.2.3.4/08",
    "10.2.3.4/16/2",
    "/16",
    "2001:db8::/129",
    "2001:db8:::1",
    "[2001:db8::1]",
    "fe80::1%eth0",
    "10.2.3.4 ",
  ])("rejects %j", (entry) => {
    expect(isIpEntry(entry)).toBe(false);
  });

  it("reads one trimmed entry per non-empty line", () => {
    expect(allowlistEntries(" 10.0.0.1 \r\n\n  \n2001:db8::/32\n")).toEqual([
      "10.0.0.1",
      "2001:db8::/32",
    ]);
    expect(allowlistEntries("")).toEqual([]);
  });
});

describe("service key mask", () => {
  it("keeps only the prefix and the last four characters", () => {
    const masked = maskServiceKey("mcp_Lm3aR8vXk2nYpQ4tW9eHc0Jf6uDs1bVg");
    expect(masked.startsWith("mcp_")).toBe(true);
    expect(masked.endsWith("1bVg")).toBe(true);
    expect(masked).not.toContain("Lm3aR8");
  });

  it("hides short values entirely", () => {
    expect(maskServiceKey("short")).toBe("•••••");
  });
});
