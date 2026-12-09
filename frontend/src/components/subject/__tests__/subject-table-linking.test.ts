import { describe, expect, it, vi } from "vitest";
import { linkSubjectTables } from "../subject-table-linking";

describe("linkSubjectTables", () => {
  it("separates newly linked items from concurrent duplicates", async () => {
    const link = vi.fn(async (id: string) =>
      id === "existing" ? ("already-linked" as const) : ("linked" as const),
    );
    await expect(linkSubjectTables(["one", "existing", "two"], link)).resolves.toEqual({
      ok: true,
      linked: ["one", "two"],
      alreadyLinked: ["existing"],
    });
    expect(link.mock.calls).toEqual([["one"], ["existing"], ["two"]]);
  });

  it("reports confirmed work and stops before sending later items after the first failed link", async () => {
    const error = new Error("Request failed.");
    const link = vi.fn(async (id: string) => {
      if (id === "failed") throw error;
      return "linked" as const;
    });
    await expect(linkSubjectTables(["first", "failed", "queued"], link)).resolves.toEqual({
      ok: false,
      linked: ["first"],
      alreadyLinked: [],
      error,
    });
    expect(link.mock.calls).toEqual([["first"], ["failed"]]);
  });
});
