import { describe, expect, it, vi } from "vitest";

vi.mock("~/api/http", () => ({
  notifyError: vi.fn(),
}));

import { notifyError } from "~/api/http";
import { relationColumnKeys } from "~/api/query-keys";
import { createXiaoaiQueryClient } from "../query";

describe("createXiaoaiQueryClient", () => {
  it("uses console-friendly query defaults", () => {
    const client = createXiaoaiQueryClient();

    expect(client.getDefaultOptions().queries).toMatchObject({
      retry: false,
      staleTime: 30_000,
      refetchOnWindowFocus: false,
    });
  });

  it("reports query failures through the shared API error notifier", async () => {
    const client = createXiaoaiQueryClient();
    const failure = new Error("request failed");

    await expect(
      client.fetchQuery({
        queryKey: ["test", "failure"],
        queryFn: async () => {
          throw failure;
        },
      }),
    ).rejects.toThrow("request failed");

    expect(notifyError).toHaveBeenCalledWith(failure, expect.any(String));
  });

  it("invalidates fresh column metadata for a synced table across subjects", async () => {
    const client = createXiaoaiQueryClient();
    const first = relationColumnKeys.table("subject-a", "synced");
    const second = relationColumnKeys.table("subject-b", "synced");
    const unrelated = relationColumnKeys.table("subject-a", "other");
    for (const key of [first, second, unrelated]) {
      client.setQueryData(key, ["old_column"]);
    }

    await client.invalidateQueries(relationColumnKeys.forTable("synced"));

    const fetchColumns = vi.fn(async () => ["new_column"]);
    await expect(client.fetchQuery({ queryKey: first, queryFn: fetchColumns })).resolves.toEqual([
      "new_column",
    ]);
    await expect(client.fetchQuery({ queryKey: second, queryFn: fetchColumns })).resolves.toEqual([
      "new_column",
    ]);
    await expect(
      client.fetchQuery({ queryKey: unrelated, queryFn: fetchColumns }),
    ).resolves.toEqual(["old_column"]);
    expect(fetchColumns).toHaveBeenCalledTimes(2);
  });
});
