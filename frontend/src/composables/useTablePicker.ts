import { ref } from "vue";
import { allPages } from "~/api/http";
import { listTableInfos } from "~/api/tableinfo";
import { listTableColumns } from "~/api/column";
import type { TableColumnVO } from "~/api/column";

/** A platform table option with metadata used to echo current values. */
export interface TableInfoEntry {
  id: string;
  schema: string;
  name: string;
  description: string;
  aliases: string[];
}

/**
 * Module-level caches shared by all table-picker forms (tool-test params).
 * Reset by the dialog shell on each open so stale lists are refetched.
 */
type Lookup<T> = Record<string, T[] | "loading" | "failed" | undefined>;
const tablesByDs = ref<Lookup<TableInfoEntry>>({});
const columnsByTable = ref<Lookup<TableColumnVO>>({});

function loaded<T>(result: Lookup<T>[string]): T[] {
  return Array.isArray(result) ? result : [];
}

/** Clear cached table/column lists (call when the test dialog opens). */
export function resetTablePickerCache() {
  tablesByDs.value = {};
  columnsByTable.value = {};
}

/** The table a tool-test form row points at. */
interface TableRef {
  data_source_id?: string;
  schema?: string;
  table?: string;
}

interface MetadataRow extends Required<TableRef> {
  column: string;
  description: string;
  aliases: string[];
}

export function useTablePicker() {
  const ensureTablesLoaded = async (dsId: string) => {
    const cache = tablesByDs.value;
    if (!dsId || cache[dsId] === "loading" || Array.isArray(cache[dsId])) return;
    cache[dsId] = "loading";
    try {
      const tables = await allPages((page) => listTableInfos(dsId, page, 100));
      cache[dsId] = tables.map((t) => ({
        id: t.id,
        schema: t.schema,
        name: t.name,
        description: t.description ?? "",
        aliases: t.aliases ?? [],
      }));
    } catch {
      cache[dsId] = "failed";
    }
  };

  const tableLoadingFor = (entry: TableRef) =>
    tablesByDs.value[entry.data_source_id ?? ""] === "loading";
  const tableFailedFor = (entry: TableRef) =>
    tablesByDs.value[entry.data_source_id ?? ""] === "failed";

  const schemaOptionsFor = (entry: TableRef) =>
    [
      ...new Set(
        loaded(tablesByDs.value[entry.data_source_id ?? ""])
          .map((t) => t.schema)
          .filter(Boolean),
      ),
    ].sort();

  /**
   * Tables of the entry's data source, narrowed to its schema. Options are keyed by table id;
   * without a schema filter the label carries the schema, so same-named tables stay distinct.
   */
  const tableOptionsFor = (entry: TableRef) =>
    loaded(tablesByDs.value[entry.data_source_id ?? ""])
      .filter((t) => !entry.schema || t.schema === entry.schema)
      .map((t) => ({
        id: t.id,
        label: entry.schema || !t.schema ? t.name : `${t.schema}.${t.name}`,
      }));

  const colKey = (entry: TableRef) =>
    `${entry.data_source_id ?? ""}\u0000${entry.schema ?? ""}\u0000${entry.table ?? ""}`;

  const ensureColumnsLoaded = async (entry: TableRef) => {
    const key = colKey(entry);
    const dsId = entry.data_source_id;
    const cache = columnsByTable.value;
    if (!dsId || !entry.table || cache[key] === "loading" || Array.isArray(cache[key])) return;
    const table = findTableInDs(entry);
    if (!table) return;
    cache[key] = "loading";
    try {
      cache[key] = await allPages((page) => listTableColumns(dsId, table.id, page, 100));
    } catch {
      cache[key] = "failed";
    }
  };

  const columnLoadingFor = (entry: TableRef) => columnsByTable.value[colKey(entry)] === "loading";
  const columnFailedFor = (entry: TableRef) => columnsByTable.value[colKey(entry)] === "failed";

  const columnOptionsFor = (entry: TableRef) =>
    loaded(columnsByTable.value[colKey(entry)]).map((c) => c.name);

  const findTableInDs = (entry: TableRef) =>
    loaded(tablesByDs.value[entry.data_source_id ?? ""]).find(
      (t) => t.name === entry.table && (!entry.schema || t.schema === entry.schema),
    );

  /** Id of the table the entry names, the value of its table picker. */
  const tableIdFor = (entry: TableRef) => findTableInDs(entry)?.id ?? "";

  /** Points the entry at the picked table option, filling in its schema; an empty id clears it. */
  const selectTable = (entry: TableRef, id: string | undefined) => {
    const table = loaded(tablesByDs.value[entry.data_source_id ?? ""]).find((t) => t.id === id);
    if (table) entry.schema = table.schema;
    entry.table = table?.name ?? "";
  };

  /** Data source picked: reset dependent fields. */
  const onDsPicked = (entry: MetadataRow) => {
    entry.schema = "";
    entry.table = "";
    entry.column = "";
    entry.description = "";
    entry.aliases = [];
  };

  /** Table picked: refresh and echo current table description/aliases, then load its columns. */
  const onTablePicked = async (entry: MetadataRow) => {
    entry.column = "";
    entry.description = "";
    entry.aliases = [];
    const table = findTableInDs(entry);
    if (!table) return;
    // Refresh current values — the open-dialog cache may be stale (other clients may have updated)
    try {
      const matches = await allPages((page) =>
        listTableInfos(entry.data_source_id, page, 100, table.name),
      );
      if (tableIdFor(entry) !== table.id) return;
      const fresh = matches.find(
        (t) => t.name === table.name && (!entry.schema || t.schema === entry.schema),
      );
      if (fresh) {
        entry.description = fresh.description ?? "";
        entry.aliases = fresh.aliases ? [...fresh.aliases] : [];
      }
    } catch {
      /* keep empty values on failure */
    }
    ensureColumnsLoaded(entry);
  };

  /** Table picked in column metadata form: clear column & metadata, load columns (do NOT echo table metadata). */
  const onTablePickedForColumn = (entry: MetadataRow) => {
    entry.column = "";
    entry.description = "";
    entry.aliases = [];
    ensureColumnsLoaded(entry);
  };

  /** Column picked: echo current column description/aliases. */
  const onColumnPicked = (entry: MetadataRow) => {
    const col = loaded(columnsByTable.value[colKey(entry)]).find((c) => c.name === entry.column);
    entry.description = col?.description ?? "";
    entry.aliases = col?.aliases ? [...col.aliases] : [];
  };

  return {
    tableFailedFor,
    tableLoadingFor,
    columnFailedFor,
    columnLoadingFor,
    ensureTablesLoaded,
    schemaOptionsFor,
    tableOptionsFor,
    tableIdFor,
    selectTable,
    ensureColumnsLoaded,
    columnOptionsFor,
    findTableInDs,
    onDsPicked,
    onTablePicked,
    onTablePickedForColumn,
    onColumnPicked,
  };
}
