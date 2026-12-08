import { beforeEach, describe, expect, it, vi } from "vitest";
import { createApp } from "vue";
import { QueryClient, VUE_QUERY_CLIENT } from "@tanstack/vue-query";
import type { AssistantDraftItem } from "~/api/assistant";

vi.mock("vue-i18n", async (importOriginal) => ({
  ...(await importOriginal<typeof import("vue-i18n")>()),
  useI18n: () => ({ t: (key: string) => key }),
}));
vi.mock("~/composables/confirm", () => ({ confirm: vi.fn() }));
vi.mock("~/api/assistant", () => ({ applyAssistantItem: vi.fn(), previewAssistant: vi.fn() }));
vi.mock("~/api/http", async () => ({
  normalizeError: (await import("~/api/error")).normalizeError,
  notifyError: vi.fn(),
}));

import { applyAssistantItem } from "~/api/assistant";
import { ApiError } from "~/api/error";
import { confirm as confirmMock } from "~/composables/confirm";
import { notifyError } from "~/api/http";
import { relationColumnKeys, subjectKeys, tableInfoKeys } from "~/api/query-keys";
import { useDictionaryImport } from "../useDictionaryImport";

const confirm = vi.mocked(confirmMock);
const applyItem = vi.mocked(applyAssistantItem);

function draft(overrides: Partial<AssistantDraftItem> = {}): AssistantDraftItem {
  return {
    type: "column_description",
    target_key: "orders.amount",
    target: { datasource_id: "ds1", table_id: "t1", column_id: "c1" },
    field: "description",
    current_value: "",
    suggested_value: "Order amount",
    evidence: null,
    question: null,
    status: "ready",
    issues: [],
    ...overrides,
  };
}

function setup() {
  const client = new QueryClient();
  const app = createApp({});
  app.provide(VUE_QUERY_CLIENT, client);
  const dictionary = app.runWithContext(() => useDictionaryImport("s1"));
  const keys = {
    subject: subjectKeys.check("s1"),
    otherSubject: subjectKeys.check("s2"),
    columns: tableInfoKeys.columns("ds1", "t1"),
    otherColumns: tableInfoKeys.columns("ds1", "t2"),
    relationColumns: relationColumnKeys.table("s2", "t1"),
  };
  for (const key of Object.values(keys)) client.setQueryData(key, []);
  const invalidated = (key: readonly unknown[]) => client.getQueryState(key)?.isInvalidated;
  return { dictionary, keys, invalidated };
}

beforeEach(() => {
  vi.clearAllMocks();
});

describe("useDictionaryImport", () => {
  it("confirms overwrites once and applies nothing when declined", async () => {
    const { dictionary, keys, invalidated } = setup();
    const items = [
      draft({ status: "needs_confirmation", current_value: "Amount" }),
      draft({ target_key: "orders.status", status: "needs_confirmation", current_value: "x" }),
    ];
    confirm.mockResolvedValueOnce(false);

    await dictionary.apply(items, items);

    expect(confirm).toHaveBeenCalledTimes(1);
    expect(confirm.mock.calls[0][0]).toEqual({ title: "assistant.confirmChanges" });
    expect(applyItem).not.toHaveBeenCalled();
    expect(items.map(({ status }) => status)).toEqual(["needs_confirmation", "needs_confirmation"]);
    expect(invalidated(keys.subject)).toBe(false);

    confirm.mockResolvedValueOnce(true);
    applyItem.mockResolvedValue({ result: "applied" });
    await dictionary.apply([items[0]], items);

    expect(confirm.mock.calls[1][0]).toEqual({ title: "assistant.confirmChange" });
    expect(items[0].status).toBe("already_applied");
    expect(applyItem).toHaveBeenCalledWith("s1", items[0]);
  });

  it("reports a failed item and leaves it pending", async () => {
    const { dictionary, keys, invalidated } = setup();
    const item = draft();
    const error = new ApiError("http", 400, "bad target");
    applyItem.mockRejectedValueOnce(error);

    await dictionary.apply([item], [item]);

    expect(item.status).toBe("ready");
    expect(notifyError).toHaveBeenCalledWith(error, "common.operationFailed");
    expect(invalidated(keys.subject)).toBe(false);
    expect(invalidated(keys.columns)).toBe(false);
  });

  it("marks applied items, rebases pending siblings and refreshes affected readers", async () => {
    const { dictionary, keys, invalidated } = setup();
    const item = draft();
    const sibling = draft({ suggested_value: "Paid amount" });
    const otherField = draft({ field: "aliases", type: "column_aliases", suggested_value: "amt" });
    applyItem.mockResolvedValueOnce({ result: "applied" });

    await dictionary.apply([item], [item, sibling, otherField]);

    expect(item.status).toBe("already_applied");
    expect(sibling).toMatchObject({ current_value: "Order amount", status: "needs_confirmation" });
    expect(otherField).toMatchObject({ current_value: "", status: "ready" });
    expect(invalidated(keys.subject)).toBe(true);
    expect(invalidated(keys.columns)).toBe(true);
    expect(invalidated(keys.relationColumns)).toBe(true);
    expect(invalidated(keys.otherSubject)).toBe(false);
    expect(invalidated(keys.otherColumns)).toBe(false);
  });
});
