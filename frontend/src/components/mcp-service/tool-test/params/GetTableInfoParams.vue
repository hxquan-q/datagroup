<script setup lang="ts">
import { computed, nextTick, useTemplateRef } from "vue";
import { useFieldArray, useForm } from "vee-validate";
import { useI18n } from "vue-i18n";
import { Plus, Trash2 } from "@lucide/vue";
import { z } from "zod";
import { Button } from "~/components/ui/button";
import { FormControl, FormField, FormItem, FormLabel, FormMessage } from "~/components/ui/form";
import { useTablePicker } from "~/composables/useTablePicker";
import { toTypedSchema } from "~/lib/form-schema";
import { stripEmpty } from "~/utils/stripEmpty";

const props = defineProps<{
  dataSources: { id: string; name: string }[];
  toolType: "GET_TABLE_INFO" | "UPDATE_TABLE_INFO" | "UPDATE_COLUMN_INFO";
}>();
const { t } = useI18n();
const form = useTemplateRef<HTMLFormElement>("form");
const editColumn = props.toolType === "UPDATE_COLUMN_INFO";
const editTable = props.toolType === "UPDATE_TABLE_INFO";
const picker = useTablePicker();
const required = (name: string) =>
  z.string().min(1, t("mcpService.toolTest.requiredHint", { name }));
const row = z.object({
  data_source_id: required(t("common.dataSource")),
  schema: z.string(),
  table: required(t("mcpService.toolTest.fieldTable")),
  column: editColumn ? required(t("mcpService.toolTest.fieldColumn")) : z.string(),
  description: z.string(),
  aliases: z.array(z.string()),
});
type Row = z.infer<typeof row>;
const emptyRow = (): Row => ({
  data_source_id: "",
  schema: "",
  table: "",
  column: "",
  description: "",
  aliases: [],
});

const { validate } = useForm({
  validationSchema: toTypedSchema(z.object({ tables: z.array(row) })),
  initialValues: { tables: [emptyRow()] },
});
const { fields, push, remove } = useFieldArray<Row>("tables");
const canAddRow = computed(() => {
  const last = fields.value.at(-1)?.value;
  return Boolean(
    last?.data_source_id &&
    (!editTable || last.table) &&
    (!editColumn || (last.table && last.column)),
  );
});

function pickSource(entry: Row) {
  picker.onDsPicked(entry);
  void picker.ensureTablesLoaded(entry.data_source_id);
}

function pickTable(entry: Row, id: string | undefined) {
  if (id && picker.tableIdFor(entry) === id) return;
  picker.selectTable(entry, id);
  if (editColumn) picker.onTablePickedForColumn(entry);
  if (editTable) void picker.onTablePicked(entry);
}

defineExpose({
  validate: async () => {
    const { valid } = await validate();
    if (!valid) {
      await nextTick();
      form.value
        ?.querySelector<HTMLElement>('[aria-invalid="true"] input, input[aria-invalid="true"]')
        ?.focus();
    }
    return valid;
  },
  getArgs: () => {
    const rows = fields.value.map((field) => field.value);
    if (editColumn) return { columns: rows.map(stripEmpty) };
    if (editTable) return { tables: rows.map(stripEmpty) };
    return {
      tables: rows.map(({ data_source_id, schema, table }) => ({
        data_source_id,
        schema: schema || null,
        table,
      })),
    };
  },
});
</script>

<template>
  <form ref="form" class="flex flex-col gap-3" @submit.prevent>
    <fieldset
      v-for="({ value: entry, key }, i) in fields"
      :key="key"
      class="grid min-w-0 gap-2 border-b border-(--stroke-default) pb-3"
    >
      <legend class="flex w-full items-center justify-between text-xs font-medium">
        {{
          t(editColumn ? "mcpService.toolTest.columnRow" : "mcpService.toolTest.tableRow", {
            n: i + 1,
          })
        }}
        <Button
          type="button"
          variant="ghost"
          size="icon-sm"
          :aria-label="t('common.delete')"
          :disabled="fields.length <= 1"
          class="text-destructive hover:text-destructive"
          @click="remove(i)"
          ><Trash2 aria-hidden="true"
        /></Button>
      </legend>
      <FormField v-slot="{ errorMessage }" :name="`tables[${i}].data_source_id`">
        <FormItem>
          <FormLabel>{{ t("common.dataSource") }}</FormLabel>
          <FormControl>
            <el-select
              v-model="entry.data_source_id"
              :aria-label="errorMessage"
              :teleported="false"
              :placeholder="t('mcpService.toolTest.dataSourcePlaceholder')"
              filterable
              @change="pickSource(entry)"
            >
              <el-option v-for="ds in dataSources" :key="ds.id" :label="ds.name" :value="ds.id" />
            </el-select>
          </FormControl>
          <FormMessage />
        </FormItem>
      </FormField>
      <div class="grid grid-cols-2 gap-2">
        <FormField :name="`tables[${i}].schema`">
          <FormItem class="min-w-0">
            <FormLabel>{{ t("mcpService.toolTest.objectSchema") }}</FormLabel>
            <FormControl>
              <el-select
                v-model="entry.schema"
                :teleported="false"
                :placeholder="t('mcpService.toolTest.schemaPlaceholder')"
                filterable
                clearable
                value-on-clear=""
                :loading="picker.tableLoadingFor(entry)"
                :disabled="!entry.data_source_id"
                @change="pickTable(entry, undefined)"
              >
                <el-option
                  v-for="s in picker.schemaOptionsFor(entry)"
                  :key="s"
                  :label="s"
                  :value="s"
                />
              </el-select>
            </FormControl>
            <FormMessage />
          </FormItem>
        </FormField>
        <FormField v-slot="{ errorMessage }" :name="`tables[${i}].table`">
          <FormItem class="min-w-0">
            <FormLabel>{{ t("mcpService.toolTest.fieldTable") }}</FormLabel>
            <FormControl>
              <el-select
                :aria-label="errorMessage"
                :teleported="false"
                :model-value="picker.tableIdFor(entry)"
                :placeholder="t('mcpService.toolTest.tablePlaceholder')"
                filterable
                clearable
                :disabled="!entry.data_source_id"
                :loading="picker.tableLoadingFor(entry)"
                @update:model-value="pickTable(entry, $event)"
              >
                <el-option
                  v-for="table in picker.tableOptionsFor(entry)"
                  :key="table.id"
                  :label="table.label"
                  :value="table.id"
                />
              </el-select>
            </FormControl>
            <FormMessage />
          </FormItem>
        </FormField>
      </div>
      <UpdateColumnInfoParams
        v-if="editColumn"
        v-model:column="entry.column"
        :index="i"
        :source="entry"
        @change="picker.onColumnPicked(entry)"
      />
      <UpdateTableInfoParams
        v-if="editColumn || editTable"
        v-model:description="entry.description"
        v-model:aliases="entry.aliases"
        :index="i"
      />
    </fieldset>
    <Button
      type="button"
      variant="outline"
      size="sm"
      :disabled="!canAddRow"
      @click="push(emptyRow())"
    >
      <Plus aria-hidden="true" />
      {{ t("mcpService.toolTest.addRow") }}
    </Button>
  </form>
</template>
