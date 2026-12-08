import { useQuery } from "@tanstack/vue-query";
import { computed, ref, watch } from "vue";
import { getSchemas, getTables } from "~/api/datasource";
import { datasourceKeys } from "~/api/query-keys";
import { batchAddTables, getAddedTables, type AddTableRequest } from "~/api/tableinfo";

export function tableKey({ schema, name }: AddTableRequest) {
  return JSON.stringify([schema, name.toLowerCase()]);
}

export function useTableImport(
  datasourceId: () => string,
  defaultSchema: () => string | undefined,
) {
  const visible = ref(false);
  const schema = ref("");
  const keyword = ref("");
  const queue = ref(new Map<string, AddTableRequest>());
  const submitting = ref(false);
  const catalog = useQuery({
    queryKey: () => [...datasourceKeys.detail(datasourceId()), "import-catalog"] as const,
    queryFn: async ({ signal, queryKey }) => {
      const [schemas, added] = await Promise.all([
        getSchemas(queryKey[2], signal),
        getAddedTables(queryKey[2], signal),
      ]);
      return { schemas, added };
    },
    enabled: visible,
    gcTime: 0,
    staleTime: 0,
  });
  const tables = useQuery({
    queryKey: () =>
      [...datasourceKeys.detail(datasourceId()), "import-tables", schema.value] as const,
    queryFn: ({ signal, queryKey }) => getTables(queryKey[2], queryKey[4], signal),
    enabled: computed(() => visible.value && Boolean(schema.value)),
    gcTime: 0,
  });
  const addedKeys = computed(() => new Set(catalog.data.value?.added.map(tableKey)));
  const selected = computed(() => [...queue.value.values()]);
  const matches = computed(() => {
    const q = keyword.value.trim().toLowerCase();
    return (tables.data.value ?? []).filter(
      (table) =>
        !q || table.name.toLowerCase().includes(q) || table.comment?.toLowerCase().includes(q),
    );
  });

  const selectable = computed(() =>
    matches.value
      .map(({ name }) => ({ schema: schema.value, name }))
      .filter((item) => !addedKeys.value.has(tableKey(item))),
  );
  const bulkState = computed(() => {
    const count = selectable.value.filter((item) => queue.value.has(tableKey(item))).length;
    return count === 0 ? false : count === selectable.value.length ? true : "indeterminate";
  });

  function toggleMatches(checked: boolean) {
    if (submitting.value || !visible.value) return;
    for (const item of selectable.value) {
      if (checked) queue.value.set(tableKey(item), item);
      else queue.value.delete(tableKey(item));
    }
  }

  watch(
    [visible, () => catalog.data.value?.schemas, defaultSchema],
    ([open, schemas, preferred]) => {
      if (!open || !schemas?.length || schemas.includes(schema.value)) return;
      schema.value = preferred && schemas.includes(preferred) ? preferred : (schemas[0] ?? "");
    },
  );
  watch(schema, () => {
    keyword.value = "";
  });

  function open() {
    queue.value.clear();
    schema.value = "";
    keyword.value = "";
    visible.value = true;
  }

  function toggle(name: string, checked: boolean) {
    const item = { schema: schema.value, name };
    const key = tableKey(item);
    if (
      submitting.value ||
      !visible.value ||
      !tables.data.value?.some((t) => t.name === name) ||
      addedKeys.value.has(key)
    )
      return;
    if (checked) queue.value.set(key, item);
    else queue.value.delete(key);
  }

  function remove(item: AddTableRequest) {
    if (!submitting.value) queue.value.delete(tableKey(item));
  }

  async function submit() {
    if (!visible.value || submitting.value || !selected.value.length) return;
    const items = selected.value;
    submitting.value = true;
    try {
      const result = await batchAddTables(datasourceId(), items);
      visible.value = false;
      return { added: result.added_count, skipped: items.length - result.added_count };
    } finally {
      submitting.value = false;
    }
  }

  return {
    visible,
    schema,
    keyword,
    queue,
    selected,
    submitting,
    catalog,
    tables,
    addedKeys,
    matches,
    selectable,
    bulkState,
    toggleMatches,
    open,
    toggle,
    remove,
    submit,
  };
}
