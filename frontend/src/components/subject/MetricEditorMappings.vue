<script setup lang="ts">
import { computed, nextTick, ref } from "vue";
import { useI18n } from "vue-i18n";
import { useQueries, useQuery } from "@tanstack/vue-query";
import { Plus, Trash2 } from "@lucide/vue";
import { allPages } from "~/api/http";
import type { MetricDimension } from "~/api/metric";
import { ontologyKeys, relationColumnKeys } from "~/api/query-keys";
import { getSubjectTables } from "~/api/subject";
import { listRelationColumns } from "~/api/table-relation";
import { Button } from "~/components/ui/button";
import { Input } from "~/components/ui/input";

/**
 * Table and column pickers offer the subject's registered metadata and accept typed values.
 * A field without loaded metadata options is a plain text input.
 */
const props = defineProps<{ invalid?: boolean; subjectId: string; factSchema?: string }>();
const entries = defineModel<MetricDimension[]>({ required: true });
const { t } = useI18n();
const container = ref<HTMLElement>();
const textFields = ["name", "schema"] as const;
type Field = "name" | "schema" | "table_name" | "column";
const fieldLabel = (field: Field) => {
  switch (field) {
    case "name":
      return t("metric.dimensionName");
    case "schema":
      return t("metric.dimensionSchema");
    case "table_name":
      return t("metric.dimensionTable");
    case "column":
      return t("metric.dimensionColumn");
  }
};
const isIncomplete = (row: MetricDimension, field: Field) =>
  Boolean(props.invalid && field !== "schema" && !row[field]?.trim());

const tablesResource = useQuery({
  queryKey: computed(() => [...ontologyKeys.tables(props.subjectId), "relation-picker"] as const),
  queryFn: ({ queryKey: [, subjectId], signal }) =>
    allPages((page) => getSubjectTables(subjectId, page, 100, undefined, signal)),
  meta: { inlineError: true },
});
const tables = computed(() => tablesResource.data.value ?? []);
const tableKey = (schema: string, name: string) => JSON.stringify([schema, name]);
/** The name leads because the schema has its own field beside the picker. */
const tableLabel = (schema: string, name: string) => (schema ? name + " · " + schema : name);

/** An empty mapping schema resolves to the fact table's schema. */
function registeredTable(row: MetricDimension) {
  const name = row.table_name?.trim();
  const schema = row.schema?.trim() || props.factSchema?.trim() || "";
  return name
    ? tables.value.find((table) => table.name === name && (table.schema ?? "") === schema)
    : undefined;
}

const tableIds = computed(() => [
  ...new Set(entries.value.flatMap((row) => registeredTable(row)?.id ?? [])),
]);
const columnQueries = useQueries({
  queries: () =>
    tableIds.value.map((tableId) => ({
      queryKey: relationColumnKeys.table(props.subjectId, tableId),
      queryFn: ({ signal }: { signal: AbortSignal }) =>
        listRelationColumns(props.subjectId, tableId, signal),
      meta: { inlineError: true },
    })),
});
function columnQuery(row: MetricDimension) {
  const id = registeredTable(row)?.id;
  return id ? columnQueries.value[tableIds.value.indexOf(id)] : undefined;
}
const metadataFailed = computed(
  () => tablesResource.isError.value || columnQueries.value.some((query) => query.isError),
);

function tableValue(row: MetricDimension) {
  const table = registeredTable(row);
  if (table) return tableKey(table.schema ?? "", table.name);
  return row.table_name?.trim() ? tableKey(row.schema?.trim() ?? "", row.table_name.trim()) : "";
}
function tableOptions(row: MetricDimension) {
  const options = tables.value.map((table) => ({
    value: tableKey(table.schema ?? "", table.name),
    label: tableLabel(table.schema ?? "", table.name),
  }));
  const current = tableValue(row);
  if (current && !options.some((option) => option.value === current)) {
    const name = row.table_name?.trim() ?? "";
    options.unshift({ value: current, label: t("metric.editor.mappingUnlisted", { name }) });
  }
  return options;
}
/** A typed name selects the registered table it names, preferring the row's effective schema. */
function pickTable(row: MetricDimension, value: string) {
  const named = tables.value.filter((item) => item.name === value.trim());
  const schema = row.schema?.trim() || props.factSchema?.trim() || "";
  const table =
    tables.value.find((item) => tableKey(item.schema ?? "", item.name) === value) ??
    (named.length === 1 ? named[0] : named.find((item) => (item.schema ?? "") === schema));
  if (table) {
    row.schema = table.schema ?? "";
    row.table_name = table.name;
  } else if (value !== tableValue(row)) {
    row.table_name = value.trim();
  }
}
function columnOptions(row: MetricDimension) {
  const options = (columnQuery(row)?.data ?? []).map(({ name, column_type }) => ({
    value: name,
    label: column_type ? name + " · " + column_type : name,
  }));
  const saved = row.column?.trim();
  if (saved && !options.some((option) => option.value === saved)) {
    options.unshift({ value: saved, label: t("metric.editor.mappingUnlisted", { name: saved }) });
  }
  return options;
}

async function add() {
  entries.value = [
    ...entries.value,
    { name: "", schema: "", table_name: "", column: "", description: "" },
  ];
  await nextTick();
  container.value
    ?.querySelector<HTMLElement>(`#metric-mapping-${entries.value.length - 1}-name`)
    ?.focus();
}
async function remove(index: number) {
  entries.value = entries.value.filter((_, i) => i !== index);
  await nextTick();
  const row = Math.min(index, entries.value.length - 1);
  container.value
    ?.querySelector<HTMLElement>(row < 0 ? "#metric-mapping-add" : `#metric-mapping-${row}-name`)
    ?.focus();
}
</script>

<template>
  <div ref="container" class="mapping-controls">
    <div class="mapping-heading">
      <div class="min-w-0">
        <h3 class="mapping-title">{{ t("metric.editor.mappingTitle") }}</h3>
        <p class="mapping-hint">{{ t("metric.editor.mappingHint") }}</p>
      </div>
      <Button id="metric-mapping-add" type="button" variant="outline" @click="add">
        <Plus :size="15" :stroke-width="1.75" aria-hidden="true" />
        {{ t("metric.addDimensionMapping") }}
      </Button>
    </div>
    <p v-if="invalid" id="metric-mapping-error" class="mapping-error">
      {{ t("metric.dimensionMappingRequired") }}
    </p>
    <p v-if="entries.length && metadataFailed" class="mapping-hint" role="status">
      {{ t("metric.editor.mappingMetadataFailed") }}
    </p>
    <p v-if="!entries.length" class="mapping-empty">{{ t("metric.editor.mappingEmpty") }}</p>
    <div v-else class="mapping-list">
      <fieldset v-for="(row, index) in entries" :key="index" class="mapping-row">
        <legend class="sr-only">{{ t("metric.editor.mappingRow", { row: index + 1 }) }}</legend>
        <div v-for="field in textFields" :key="field" class="mapping-field">
          <label :for="`metric-mapping-${index}-${field}`">{{ fieldLabel(field) }}</label>
          <Input
            :id="`metric-mapping-${index}-${field}`"
            v-model="row[field]"
            :aria-invalid="isIncomplete(row, field) || undefined"
            :aria-describedby="isIncomplete(row, field) ? 'metric-mapping-error' : undefined"
            spellcheck="false"
          />
        </div>
        <div class="mapping-field">
          <label :for="`metric-mapping-${index}-table_name`">{{ fieldLabel("table_name") }}</label>
          <el-select
            v-if="tables.length"
            :id="`metric-mapping-${index}-table_name`"
            :model-value="tableValue(row)"
            :aria-label="fieldLabel('table_name')"
            :aria-invalid="isIncomplete(row, 'table_name') || undefined"
            :placeholder="t('metric.editor.mappingPickTable')"
            filterable
            allow-create
            default-first-option
            class="w-full"
            @update:model-value="pickTable(row, $event)"
          >
            <el-option
              v-for="option in tableOptions(row)"
              :key="option.value"
              :label="option.label"
              :value="option.value"
            />
          </el-select>
          <Input
            v-else
            :id="`metric-mapping-${index}-table_name`"
            v-model="row.table_name"
            :aria-invalid="isIncomplete(row, 'table_name') || undefined"
            :aria-describedby="isIncomplete(row, 'table_name') ? 'metric-mapping-error' : undefined"
            spellcheck="false"
          />
        </div>
        <div class="mapping-field">
          <label :for="`metric-mapping-${index}-column`">{{ fieldLabel("column") }}</label>
          <el-select
            v-if="columnQuery(row)?.data?.length"
            :id="`metric-mapping-${index}-column`"
            v-model="row.column"
            :aria-label="fieldLabel('column')"
            :aria-invalid="isIncomplete(row, 'column') || undefined"
            :placeholder="t('metric.editor.mappingPickColumn')"
            filterable
            allow-create
            default-first-option
            class="w-full"
          >
            <el-option
              v-for="option in columnOptions(row)"
              :key="option.value"
              :label="option.label"
              :value="option.value"
            />
          </el-select>
          <Input
            v-else
            :id="`metric-mapping-${index}-column`"
            v-model="row.column"
            :aria-invalid="isIncomplete(row, 'column') || undefined"
            :aria-describedby="isIncomplete(row, 'column') ? 'metric-mapping-error' : undefined"
            spellcheck="false"
          />
        </div>
        <Button
          type="button"
          variant="ghost"
          size="icon"
          class="mapping-remove"
          :aria-label="t('metric.editor.removeMapping', { row: index + 1 })"
          @click="remove(index)"
        >
          <Trash2 :size="15" :stroke-width="1.75" aria-hidden="true" />
        </Button>
      </fieldset>
    </div>
  </div>
</template>

<style scoped>
.mapping-controls {
  display: grid;
  gap: 12px;
  min-width: 0;
  container-type: inline-size;
}
.mapping-heading {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  flex-wrap: wrap;
  gap: 8px 16px;
}
.mapping-title {
  color: var(--ink-primary);
  font-size: var(--font-size-body);
  font-weight: 600;
}
.mapping-hint,
.mapping-empty {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.6;
}
.mapping-empty {
  padding: 12px 0;
  border-block: 1px solid var(--stroke-default);
}
.mapping-error {
  color: var(--color-destructive);
  font-size: var(--font-size-support);
}
.mapping-row {
  display: grid;
  min-width: 0;
  grid-template-columns: repeat(4, minmax(0, 1fr)) auto;
  align-items: end;
  gap: 8px;
  padding-block: 12px;
  border-block: 1px solid var(--stroke-default);
}
.mapping-row + .mapping-row {
  border-block-start: 0;
}
.mapping-field {
  display: grid;
  min-width: 0;
  gap: 4px;
}
.mapping-field label {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}
.mapping-field input,
.mapping-field :deep(.ep-select__selected-item) {
  font-family: var(--font-mono);
}
.mapping-remove {
  color: var(--status-danger);
}
@container (width < 520px) {
  .mapping-row {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .mapping-remove {
    grid-column: -2 / -1;
    justify-self: end;
  }
}
@media (width < 768px) {
  .mapping-heading button,
  .mapping-remove {
    min-height: 40px;
  }
  .mapping-remove {
    min-width: 40px;
  }
}
</style>
