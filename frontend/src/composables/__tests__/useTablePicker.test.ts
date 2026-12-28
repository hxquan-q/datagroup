import { beforeEach, describe, expect, it, vi } from "vitest";
import type { PageResponse } from "~/api/types";
import type { TableInfoVO } from "~/api/tableinfo";

vi.mock("vue-sonner", () => ({ toast: { error: vi.fn() } }));
vi.mock("~/api/tableinfo", () => ({ listTableInfos: vi.fn() }));
vi.mock("~/api/column", () => ({ listTableColumns: vi.fn() }));

import { listTableInfos } from "~/api/tableinfo";
import { listTableColumns } from "~/api/column";
import { resetTablePickerCache, useTablePicker } from "../useTablePicker";

const listTables = vi.mocked(listTableInfos);
const listColumns = vi.mocked(listTableColumns);

function page<T>(data: T[], current: number, totalPages: number): PageResponse<T> {
  return { data, total: totalPages * 100, page: current, size: 100, total_pages: totalPages };
}

function table(id: string): TableInfoVO {
  return { id, name: id, schema: "public", datasource_id: "ds" };
}

function deferred<T>() {
  let resolve!: (value: T) => void;
  const promise = new Promise<T>((done) => {
    resolve = done;
  });
  return { promise, resolve };
}

beforeEach(() => {
  resetTablePickerCache();
  listTables.mockReset();
  listColumns.mockReset();
});

describe("useTablePicker", () => {
  it("retries failed lookups while keeping successful empty results", async () => {
    const picker = useTablePicker();
    const entry = { data_source_id: "ds", schema: "public", table: "stock" };
    listTables
      .mockRejectedValueOnce(new Error("offline"))
      .mockResolvedValueOnce(page([table("stock")], 1, 1));
    listColumns.mockRejectedValueOnce(new Error("offline")).mockResolvedValueOnce(page([], 1, 1));
    await picker.ensureTablesLoaded("ds");
    expect(picker.tableFailedFor(entry)).toBe(true);
    await picker.ensureTablesLoaded("ds");
    expect(picker.tableFailedFor(entry)).toBe(false);
    await picker.ensureColumnsLoaded(entry);
    expect(picker.columnFailedFor(entry)).toBe(true);
    await picker.ensureColumnsLoaded(entry);
    expect(picker.columnFailedFor(entry)).toBe(false);
    await picker.ensureColumnsLoaded(entry);
    expect(listColumns).toHaveBeenCalledTimes(2);
  });
  it("loads every page of tables and columns", async () => {
    listTables.mockImplementation(async (_ds, current) => page([table(`t${current}`)], current, 3));
    listColumns.mockImplementation(async (_ds, _table, current) =>
      page([{ name: `c${current}` }], current, 2),
    );
    const picker = useTablePicker();

    await picker.ensureTablesLoaded("ds");
    const entry = { data_source_id: "ds", schema: "", table: "t3" };
    expect(picker.tableOptionsFor(entry).map(({ id }) => id)).toEqual(["t1", "t2", "t3"]);

    await picker.ensureColumnsLoaded(entry);
    expect(picker.columnOptionsFor(entry)).toEqual(["c1", "c2"]);
    expect(listTables).toHaveBeenCalledTimes(3);
    expect(listColumns).toHaveBeenCalledTimes(2);
  });

  it("tracks the loading state of each data source separately", async () => {
    const first = deferred<PageResponse<TableInfoVO>>();
    const second = deferred<PageResponse<TableInfoVO>>();
    listTables.mockImplementation((ds) => (ds === "a" ? first.promise : second.promise));
    const picker = useTablePicker();
    const a = { data_source_id: "a" };
    const b = { data_source_id: "b" };

    const loadingA = picker.ensureTablesLoaded("a");
    const loadingB = picker.ensureTablesLoaded("b");
    expect(picker.tableLoadingFor(a)).toBe(true);
    expect(picker.tableLoadingFor(b)).toBe(true);

    first.resolve(page([table("a1")], 1, 1));
    await loadingA;
    expect(picker.tableLoadingFor(a)).toBe(false);
    expect(picker.tableLoadingFor(b)).toBe(true);

    second.resolve(page([table("b1")], 1, 1));
    await loadingB;
    expect(picker.tableLoadingFor(b)).toBe(false);
    expect(picker.tableOptionsFor(b)).toEqual([{ id: "b1", label: "public.b1" }]);
  });

  it("keeps same-named tables in different schemas apart", async () => {
    listTables.mockResolvedValue(
      page(
        [
          { id: "t1", name: "orders", schema: "sales", datasource_id: "ds" },
          { id: "t2", name: "orders", schema: "archive", datasource_id: "ds" },
        ],
        1,
        1,
      ),
    );
    const picker = useTablePicker();
    await picker.ensureTablesLoaded("ds");
    const entry = { data_source_id: "ds", schema: "", table: "" };

    expect(picker.tableOptionsFor(entry).map(({ label }) => label)).toEqual([
      "sales.orders",
      "archive.orders",
    ]);

    picker.selectTable(entry, "t2");
    expect(entry).toMatchObject({ schema: "archive", table: "orders" });
    expect(picker.tableIdFor(entry)).toBe("t2");
    expect(picker.tableOptionsFor(entry)).toEqual([{ id: "t2", label: "orders" }]);

    picker.selectTable(entry, undefined);
    expect(entry).toMatchObject({ schema: "archive", table: "" });
  });
});
