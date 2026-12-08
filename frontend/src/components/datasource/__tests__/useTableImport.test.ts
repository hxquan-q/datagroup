import { QueryClient, VUE_QUERY_CLIENT } from "@tanstack/vue-query";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { createApp, effectScope, nextTick } from "vue";
import { getSchemas, getTables, type TableVO } from "~/api/datasource";
import { batchAddTables, getAddedTables } from "~/api/tableinfo";
import { useTableImport } from "../useTableImport";

vi.mock("~/api/datasource", () => ({ getSchemas: vi.fn(), getTables: vi.fn() }));
vi.mock("~/api/tableinfo", () => ({ getAddedTables: vi.fn(), batchAddTables: vi.fn() }));

const cleanups: (() => void)[] = [];
function setup(preferred = "sales") {
  const scope = effectScope();
  const app = createApp({});
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  app.provide(VUE_QUERY_CLIENT, client);
  cleanups.push(() => {
    scope.stop();
    client.clear();
  });
  return app.runWithContext(() =>
    scope.run(() =>
      useTableImport(
        () => "source",
        () => preferred,
      ),
    )!,
  );
}

beforeEach(() => {
  vi.resetAllMocks();
  vi.mocked(getSchemas).mockResolvedValue(["audit", "sales"]);
  vi.mocked(getAddedTables).mockResolvedValue([{ schema: "audit", name: "EXISTING" }]);
  vi.mocked(getTables).mockResolvedValue([
    { name: "orders", comment: "Retail ledger" },
    { name: "existing" },
  ]);
  vi.mocked(batchAddTables).mockResolvedValue({ added_count: 1, table_ids: ["123"] });
});
afterEach(() => {
  while (cleanups.length) cleanups.pop()?.();
});

describe("data-source table import", () => {
  it("retains qualified selections across schemas and filtering, removes one without removing its namesake", async () => {
    const modal = setup();
    expect(getSchemas).not.toHaveBeenCalled();
    modal.open();
    await vi.waitFor(() => expect(modal.matches.value.length).toBe(2));
    expect(modal.schema.value).toBe("sales");
    modal.toggle("orders", true);
    modal.toggle("orders", true);
    modal.keyword.value = "ledger";
    expect(modal.matches.value.map((row) => row.name)).toEqual(["orders"]);
    modal.schema.value = "audit";
    await vi.waitFor(() =>
      expect(modal.tables.isSuccess.value && modal.keyword.value === "").toBe(true),
    );
    modal.toggle("orders", true);
    modal.toggle("existing", true);
    expect(modal.selected.value).toEqual([
      { schema: "sales", name: "orders" },
      { schema: "audit", name: "orders" },
    ]);
    modal.keyword.value = "nothing";
    expect(modal.matches.value).toEqual([]);
    modal.remove({ schema: "sales", name: "orders" });
    expect(modal.selected.value).toEqual([{ schema: "audit", name: "orders" }]);
    await modal.submit();
    expect(batchAddTables).toHaveBeenCalledWith("source", [{ schema: "audit", name: "orders" }]);
  });

  it("bulk selection changes only eligible matches in the current schema", async () => {
    const modal = setup();
    modal.open();
    await vi.waitFor(() => expect(modal.matches.value.length).toBe(2));
    modal.toggle("orders", true);
    expect(modal.bulkState.value).toBe("indeterminate");
    modal.toggleMatches(true);
    expect(modal.bulkState.value).toBe(true);
    modal.keyword.value = "ledger";
    modal.toggleMatches(false);
    modal.schema.value = "audit";
    await nextTick();
    await vi.waitFor(() => expect(modal.tables.isSuccess.value).toBe(true));
    expect(modal.selectable.value).toEqual([{ schema: "audit", name: "orders" }]);
    modal.toggleMatches(true);
    expect(modal.selected.value).toEqual([
      { schema: "sales", name: "existing" },
      { schema: "audit", name: "orders" },
    ]);
  });

  it("submits the multi-schema queue once, reporting actual additions and concurrent duplicates", async () => {
    const modal = setup();
    modal.open();
    await vi.waitFor(() => expect(modal.matches.value.length).toBe(2));
    modal.toggle("orders", true);
    modal.schema.value = "audit";
    await nextTick();
    await vi.waitFor(() => expect(modal.matches.value.length).toBe(2));
    modal.toggle("orders", true);
    const result = modal.submit();
    expect(modal.submitting.value).toBe(true);
    modal.remove({ schema: "audit", name: "orders" });
    await modal.submit();
    expect(await result).toEqual({ added: 1, skipped: 1 });
    expect(batchAddTables).toHaveBeenCalledTimes(1);
    expect(batchAddTables).toHaveBeenCalledWith("source", [
      { schema: "sales", name: "orders" },
      { schema: "audit", name: "orders" },
    ]);
    expect(modal.visible.value).toBe(false);
    modal.open();
    expect(modal.selected.value).toEqual([]);
  });

  it("cancels old schema reads and ignores late responses, even if transport finished after switching", async () => {
    let release!: (rows: TableVO[]) => void;
    vi.mocked(getTables).mockImplementation((_source, schema) =>
      schema === "sales"
        ? new Promise((resolve) => {
            release = resolve;
          })
        : Promise.resolve([{ name: "audit_only" }]),
    );
    const modal = setup();
    modal.open();
    await vi.waitFor(() => expect(getTables).toHaveBeenCalledTimes(1));
    const signal = vi.mocked(getTables).mock.calls[0]?.[2];
    modal.schema.value = "audit";
    await vi.waitFor(() => expect(modal.matches.value).toEqual([{ name: "audit_only" }]));
    expect(signal?.aborted).toBe(true);
    release([{ name: "sales_only" }]);
    await nextTick();
    expect(modal.matches.value).toEqual([{ name: "audit_only" }]);
    modal.toggle("sales_only", true);
    expect(modal.selected.value).toEqual([]);
  });

  it("retries discovery inline and retains the selection for a failed batch", async () => {
    vi.mocked(getSchemas).mockRejectedValueOnce(new Error("Unavailable"));
    vi.mocked(getTables).mockRejectedValueOnce(new Error("Timeout"));
    vi.mocked(batchAddTables).mockRejectedValueOnce(new Error("Conflict"));
    const modal = setup("missing");
    modal.open();
    await vi.waitFor(() => expect(modal.catalog.isError.value).toBe(true));
    expect(getTables).not.toHaveBeenCalled();
    await modal.catalog.refetch();
    await vi.waitFor(() => expect(modal.tables.isError.value).toBe(true));
    expect(modal.schema.value).toBe("audit");
    await modal.tables.refetch();
    modal.toggle("orders", true);
    await expect(modal.submit()).rejects.toThrow("Conflict");
    expect(modal.visible.value).toBe(true);
    expect(modal.submitting.value).toBe(false);
    expect(await modal.submit()).toEqual({ added: 1, skipped: 0 });
  });

  it("does not discover or import anything when a connection exposes no schemas", async () => {
    vi.mocked(getSchemas).mockResolvedValue([]);
    const modal = setup();
    modal.open();
    await vi.waitFor(() => expect(modal.catalog.isSuccess.value).toBe(true));
    expect(getTables).not.toHaveBeenCalled();
    await modal.submit();
    expect(batchAddTables).not.toHaveBeenCalled();
  });
});
