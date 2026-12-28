<script setup lang="ts">
import {
  Select,
  SelectTrigger,
  SelectValue,
  SelectItem,
  SelectContent,
} from "~/components/ui/select";
import { computed, nextTick, ref, useId, watch } from "vue";
import { useQuery } from "@tanstack/vue-query";
import { ArrowRight, CircleHelp, LockKeyhole } from "@lucide/vue";
import { toast } from "vue-sonner";
import { useI18n } from "vue-i18n";
import type { TableInfoVO } from "~/api/subject";
import { normalizeError, resolveErrorMessage } from "~/api/error";
import {
  createTableRelation,
  listRelationColumns,
  updateTableRelation,
  type TableRelationVO,
} from "~/api/table-relation";
import { relationColumnKeys } from "~/api/query-keys";
import { Button } from "~/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "~/components/ui/dialog";
import { Input } from "~/components/ui/input";
import { Textarea } from "~/components/ui/textarea";
import {
  REL_CARDINALITIES,
  REL_ENDPOINTS,
  changeRelationTable,
  relationDraft,
  relationFieldAllowed,
  relationPayload,
  type RelationSide,
} from "./relation-editor-state";

const props = defineProps<{
  subjectId: string;
  tables: TableInfoVO[];
  tablesPending: boolean;
  tablesError: boolean;
  editable: boolean;
  row: TableRelationVO | null;
}>();
const open = defineModel<boolean>({ required: true });
const emit = defineEmits<{ saved: []; retryTables: [] }>();
const { t, te } = useI18n();
const id = useId();
const form = ref(relationDraft(null));
const saving = ref(false);
const failure = ref("");
const attempted = ref(false);
const notice = ref<HTMLElement>();
let opener: HTMLElement | null = null;

function useColumns(side: RelationSide) {
  const tableId = computed(() => form.value[REL_ENDPOINTS[side].table] ?? "");
  return useQuery({
    queryKey: computed(() => relationColumnKeys.table(props.subjectId, tableId.value)),
    queryFn: ({ signal, queryKey: [, subjectId, table] }) =>
      listRelationColumns(subjectId, table, signal),
    enabled: computed(() => open.value && Boolean(tableId.value)),
    meta: { inlineError: true },
  });
}
const columns = { fact: useColumns("fact"), dimension: useColumns("dimension") };
const sides = ["fact", "dimension"] as const;

const fieldLabels = {
  fact: {
    group: "relation.factTable",
    description: "relation.editor.factHint",
    column: "relation.factColumn",
  },
  dimension: {
    group: "relation.dimensionTable",
    description: "relation.editor.dimensionHint",
    column: "relation.dimensionColumn",
  },
} as const;
const tableOptions = computed(() =>
  props.tables.map((table) => ({
    value: table.id,
    label: table.schema ? table.schema + "." + table.name : table.name,
  })),
);

const tableLabels = computed(() => ({
  fact:
    tableOptions.value.find((item) => item.value === form.value.fact_table_id)?.label ??
    props.row?.fact_table_name ??
    form.value.fact_table_id,
  dimension:
    tableOptions.value.find((item) => item.value === form.value.dimension_table_id)?.label ??
    props.row?.dimension_table_name ??
    form.value.dimension_table_id,
}));
const cardinalityLabel = (value: string) =>
  te(`ontology.cardinalities.${value}`) ? t(`ontology.cardinalities.${value}`) : value;

const cardinalityHint = computed(() => {
  const key = form.value.cardinality;
  return key && te(`relation.editor.cardinalities.${key}`)
    ? t(`relation.editor.cardinalities.${key}`)
    : "";
});

const initialField = (side: RelationSide) => props.row?.[REL_ENDPOINTS[side].column];

function optionsFor(side: RelationSide) {
  const query = columns[side];
  const current = query.isSuccess.value ? (query.data.value ?? []) : [];
  const saved = initialField(side);
  return [
    ...(saved && !current.some(({ name }) => name === saved)
      ? [{ name: saved, label: t("relation.editor.savedField", { name: saved }) }]
      : []),
    ...current.map(({ name, column_type }) => ({
      name,
      label: column_type ? name + " · " + column_type : name,
    })),
  ];
}

function fieldStatus(side: RelationSide) {
  if (!form.value[REL_ENDPOINTS[side].table]) return "";
  const query = columns[side];
  if (query.isPending.value) return t("common.loading");
  if (query.isError.value) return t("relation.editor.columnsFailed");
  return !query.data.value?.length ? t("relation.editor.columnsEmpty") : "";
}

function columnValid(side: RelationSide) {
  const query = columns[side];
  return relationFieldAllowed(
    form.value[REL_ENDPOINTS[side].column],
    initialField(side),
    query.isSuccess.value ? query.data.value : undefined,
  );
}

watch(open, (active) => {
  if (!active) return;
  opener = document.activeElement instanceof HTMLElement ? document.activeElement : null;
  form.value = relationDraft(props.row);
  attempted.value = false;
  failure.value = "";
});

function setOpen(value: boolean) {
  if (!saving.value) open.value = value;
}

function onDialogKeydown(event: KeyboardEvent) {
  if (event.key !== "Escape" || !(event.target instanceof HTMLElement)) return;
  const select = event.target.closest('[role="combobox"]');
  if (!select || select.getAttribute("aria-expanded") !== "false") return;
  // Element Plus consumes Escape even when there is no dropdown to dismiss.
  event.preventDefault();
  event.stopPropagation();
  setOpen(false);
}

function pickTable(side: RelationSide, value: string) {
  if (props.row || saving.value) return;
  form.value = changeRelationTable(form.value, side, value);
  failure.value = "";
}

function pickColumn(side: RelationSide, value: string) {
  if (saving.value) return;
  form.value[REL_ENDPOINTS[side].column] = value;
  failure.value = "";
}

async function focusField(side: RelationSide, field: "table" | "column") {
  await nextTick();
  const input = document.getElementById(`${id}-${side}-${field}`);
  if (input && !input.hasAttribute("disabled")) input.focus();
  else {
    const hint = document.getElementById(`${id}-${side}-hint`);
    (hint?.querySelector("button") ?? hint)?.focus();
  }
}

async function save() {
  if (saving.value || !props.editable) return;
  attempted.value = true;
  failure.value = "";
  for (const side of sides) {
    if (!form.value[REL_ENDPOINTS[side].table]) return focusField(side, "table");
    if (!columnValid(side)) return focusField(side, "column");
  }
  saving.value = true;
  const row = props.row;
  const body = relationPayload(form.value, row);
  try {
    if (row) await updateTableRelation(row.id, body);
    else await createTableRelation(props.subjectId, body);
    toast.success(t(row ? "relation.updateSuccess" : "relation.createSuccess"));
    open.value = false;
    emit("saved");
  } catch (error) {
    failure.value = resolveErrorMessage(normalizeError(error), t("common.operationFailed"));
    await nextTick();
    notice.value?.focus();
  } finally {
    saving.value = false;
  }
}
</script>

<template>
  <Dialog :open="open" @update:open="setOpen">
    <DialogContent
      class="flex max-h-[92dvh] w-[calc(100%-1.5rem)] max-w-3xl flex-col overflow-hidden gap-4 p-4 sm:p-5"
      @pointer-down-outside="(event) => event.preventDefault()"
      @close-auto-focus="
        (event) => {
          if (opener?.isConnected) {
            event.preventDefault();
            opener.focus();
          }
        }
      "
    >
      <DialogHeader class="shrink-0 pr-5 text-left">
        <DialogTitle>{{ t(row ? "relation.editTitle" : "relation.createTitle") }}</DialogTitle>
        <DialogDescription>{{
          t(row ? "relation.editor.editHelp" : "relation.editor.createHelp")
        }}</DialogDescription>
      </DialogHeader>
      <form
        class="flex min-h-0 min-w-0 flex-col"
        @keydown.capture="onDialogKeydown"
        @submit.prevent="save"
      >
        <div class="relation-form-body min-h-0 min-w-0 space-y-4 overflow-y-auto">
          <p v-if="!editable" class="text-xs text-muted-foreground" role="status">
            {{ t("relation.editor.viewOnly") }}
          </p>
          <div v-if="tablesPending && !row" class="text-xs text-muted-foreground" role="status">
            {{ t("common.loading") }}
          </div>
          <div v-else-if="tablesError && !row" class="flex flex-wrap items-center gap-2">
            <p role="alert" class="text-xs text-destructive">
              {{ t("relation.editor.tablesFailed") }}
            </p>
            <Button type="button" variant="outline" size="sm" @click="emit('retryTables')">{{
              t("relation.editor.retry")
            }}</Button>
          </div>
          <p v-else-if="!tables.length && !row" class="text-xs text-muted-foreground">
            {{ t("relation.editor.tablesEmpty") }}
          </p>
          <div class="relation-sides">
            <fieldset v-for="side in sides" :key="side" class="relation-endpoint">
              <legend>{{ t(fieldLabels[side].group) }}</legend>
              <p class="endpoint-hint">{{ t(fieldLabels[side].description) }}</p>
              <label :for="`${id}-${side}-table`">{{ t("common.tableName") }}</label>
              <div v-if="row" :id="`${id}-${side}-table`" class="fixed-table">
                <LockKeyhole :size="14" aria-hidden="true" />
                <span class="min-w-0 truncate font-mono" :title="tableLabels[side]">{{
                  tableLabels[side]
                }}</span>
              </div>
              <el-select
                v-else
                :id="`${id}-${side}-table`"
                :model-value="form[REL_ENDPOINTS[side].table]"
                :aria-label="t(fieldLabels[side].group)"
                :aria-invalid="attempted && !form[REL_ENDPOINTS[side].table]"
                :disabled="saving || tablesPending || tablesError || !editable"
                :placeholder="t('relation.editor.pickTable')"
                :teleported="false"
                filterable
                class="w-full"
                @update:model-value="pickTable(side, $event)"
              >
                <el-option
                  v-for="item in tableOptions"
                  :key="item.value"
                  :label="item.label"
                  :value="item.value"
                />
              </el-select>
              <p v-if="attempted && !form[REL_ENDPOINTS[side].table]" class="field-error">
                {{ t("relation.editor.pickTable") }}
              </p>

              <label :for="`${id}-${side}-column`">{{ t(fieldLabels[side].column) }}</label>
              <el-select
                :id="`${id}-${side}-column`"
                :model-value="form[REL_ENDPOINTS[side].column]"
                :aria-label="t(fieldLabels[side].column)"
                :aria-invalid="attempted && !columnValid(side)"
                :aria-describedby="`${id}-${side}-hint`"
                :disabled="
                  saving ||
                  !editable ||
                  !form[REL_ENDPOINTS[side].table] ||
                  !optionsFor(side).length
                "
                :placeholder="
                  t(
                    form[REL_ENDPOINTS[side].table]
                      ? 'relation.editor.pickColumn'
                      : 'relation.editor.pickTableFirst',
                  )
                "
                :teleported="false"
                filterable
                class="w-full"
                @update:model-value="pickColumn(side, $event)"
              >
                <el-option
                  v-for="option in optionsFor(side)"
                  :key="option.name"
                  :label="option.label"
                  :value="option.name"
                />
              </el-select>
              <div :id="`${id}-${side}-hint`" class="endpoint-status" tabindex="-1">
                <p v-if="fieldStatus(side)" role="status">{{ fieldStatus(side) }}</p>
                <p
                  v-if="attempted && form[REL_ENDPOINTS[side].table] && !columnValid(side)"
                  class="field-error"
                >
                  {{ t("relation.editor.pickColumn") }}
                </p>
                <Button
                  v-if="columns[side].isError.value"
                  type="button"
                  variant="outline"
                  size="sm"
                  :disabled="saving"
                  @click="columns[side].refetch()"
                  >{{ t("relation.editor.retry") }}</Button
                >
              </div>
            </fieldset>
          </div>

          <div class="relation-cardinality">
            <div class="space-y-1.5">
              <label :for="`${id}-cardinality`">{{ t("relation.cardinality") }}</label>
              <Select v-model="form.cardinality" :disabled="saving || !editable"
                ><SelectTrigger
                  :id="`${id}-cardinality`"
                  :aria-label="t('relation.cardinality')"
                  :aria-describedby="`${id}-cardinality-hint`"
                  class="w-full"
                  ><SelectValue /></SelectTrigger
                ><SelectContent
                  ><SelectItem v-for="item in REL_CARDINALITIES" :key="item" :value="item">{{
                    cardinalityLabel(item)
                  }}</SelectItem></SelectContent
                ></Select
              >
            </div>
            <div :id="`${id}-cardinality-hint`" class="cardinality-hint">
              <CircleHelp :size="15" :stroke-width="1.75" aria-hidden="true" />
              <span>{{ cardinalityHint }}</span>
            </div>
          </div>

          <div
            v-if="form.fact_column && form.dimension_column"
            class="join-preview"
            :aria-label="t('relation.editor.preview')"
          >
            <span :title="tableLabels.fact + '.' + form.fact_column"
              >{{ tableLabels.fact }}.{{ form.fact_column }}</span
            >
            <ArrowRight :size="15" :stroke-width="1.75" aria-hidden="true" />
            <span :title="tableLabels.dimension + '.' + form.dimension_column"
              >{{ tableLabels.dimension }}.{{ form.dimension_column }}</span
            >
          </div>

          <div class="relation-notes">
            <div class="min-w-0 space-y-1.5">
              <label :for="`${id}-owner`">{{ t("relation.owner") }}</label>
              <Input :id="`${id}-owner`" v-model="form.owner" :disabled="saving || !editable" />
            </div>
            <div class="min-w-0 space-y-1.5">
              <label :for="`${id}-description`">{{ t("common.description") }}</label>
              <Textarea
                :id="`${id}-description`"
                v-model="form.description"
                :disabled="saving || !editable"
                :rows="2"
              />
            </div>
          </div>
          <p
            v-if="failure"
            ref="notice"
            tabindex="-1"
            role="alert"
            class="text-sm text-destructive"
          >
            {{ failure }}
          </p>
        </div>
        <DialogFooter class="relation-dialog-footer shrink-0">
          <Button type="button" variant="outline" :disabled="saving" @click="setOpen(false)">{{
            t("common.cancel")
          }}</Button>
          <Button
            type="submit"
            :disabled="
              saving || !editable || (!row && (tablesPending || tablesError || !tables.length))
            "
          >
            {{ t(saving ? "common.loading" : "common.save") }}
          </Button>
        </DialogFooter>
      </form>
    </DialogContent>
  </Dialog>
</template>

<style scoped>
.relation-sides,
.relation-cardinality,
.relation-notes {
  display: grid;
  min-width: 0;
  gap: 12px;
}
.relation-endpoint {
  min-width: 0;
  padding: 10px 12px 12px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
}
.relation-endpoint legend {
  padding-inline: 4px;
  color: var(--ink-primary);
  font-size: var(--font-size-body);
  font-weight: 600;
}
label {
  display: block;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  font-weight: 600;
}
.relation-endpoint label {
  margin-block: 8px 4px;
}
.endpoint-hint,
.cardinality-hint,
.endpoint-status {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}
.endpoint-status:not(:empty) p:first-child {
  margin-block-start: 4px;
}
.endpoint-status button {
  margin-block-start: 4px;
}
.field-error {
  color: var(--status-danger);
  font-size: var(--font-size-support);
}
.fixed-table,
.cardinality-hint,
.join-preview {
  display: flex;
  min-width: 0;
  align-items: center;
  gap: 8px;
}
.fixed-table {
  min-height: var(--ep-component-size);
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}
.fixed-table > svg,
.cardinality-hint > svg,
.join-preview > svg {
  flex: none;
}
.join-preview {
  background: var(--surface-subtle);
  border-radius: var(--radius-control);
  padding: 8px 12px;
  color: var(--ink-secondary);
  font: var(--font-size-support) / 1.5 monospace;
}
.join-preview > span {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
@media (width >= 640px) {
  .relation-sides,
  .relation-cardinality {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .relation-cardinality {
    align-items: end;
  }
  .cardinality-hint {
    min-height: var(--ep-component-size);
  }
  .relation-notes {
    grid-template-columns: minmax(0, 1fr) minmax(0, 2fr);
  }
}
.relation-form-body {
  padding-inline: 2px;
}
.relation-dialog-footer {
  padding-block-start: 12px;
}
@media (width < 640px) {
  .relation-dialog-footer {
    margin-block-start: 8px;
    border-block-start: 1px solid var(--stroke-default);
  }
  .relation-dialog-footer > button {
    min-height: 40px;
  }
}
</style>
