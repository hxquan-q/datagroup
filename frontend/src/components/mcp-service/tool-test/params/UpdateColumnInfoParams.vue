<script setup lang="ts">
import { Button } from "~/components/ui/button";
import { computed, reactive, watch } from "vue";
import { useI18n } from "vue-i18n";
import { Plus, Trash2 } from "@lucide/vue";
import { useTablePicker } from "~/composables/useTablePicker";
import { stripEmpty } from "~/utils/stripEmpty";

defineProps<{ dataSources: { id: string; name: string }[] }>();

const { t } = useI18n();

const {
  tableLoadingFor,
  columnLoadingFor,
  ensureTablesLoaded,
  schemaOptionsFor,
  tableOptionsFor,
  tableIdFor,
  selectTable,
  columnOptionsFor,
  onDsPicked,
  onTablePickedForColumn,
  onColumnPicked,
} = useTablePicker();

const form = reactive<{ tables: Record<string, any>[] }>({
  tables: [
    {
      data_source_id: "",
      schema: "",
      table: "",
      column: "",
      description: "",
      aliases: [],
    },
  ],
});

const canAddRow = computed(() => {
  const last = form.tables[form.tables.length - 1];
  return !!last && !!last.data_source_id && !!last.table && !!last.column;
});

const addRow = () => {
  if (!canAddRow.value) return;
  form.tables.push({
    data_source_id: "",
    schema: "",
    table: "",
    column: "",
    description: "",
    aliases: [],
  });
};

const removeRow = (i: number) => {
  if (form.tables.length > 1) {
    form.tables.splice(i, 1);
  }
};

watch(
  () => form.tables.map((e) => e.data_source_id),
  async (ids) => {
    await Promise.all(ids.map((id: string) => ensureTablesLoaded(id)));
  },
  { deep: true },
);

const rowErrors = reactive<Record<number, string>>({});

watch(
  () => form.tables,
  () => Object.keys(rowErrors).forEach((key) => delete rowErrors[Number(key)]),
  { deep: true },
);

function validateRows() {
  Object.keys(rowErrors).forEach((key) => delete rowErrors[Number(key)]);
  let valid = true;
  form.tables.forEach((entry, index) => {
    const missing: string[] = [];
    if (!entry.data_source_id) missing.push(t("common.dataSource"));
    if (!entry.table) missing.push(t("mcpService.toolTest.fieldTable"));
    if (!entry.column) missing.push(t("mcpService.toolTest.fieldColumn"));
    if (missing.length > 0) {
      rowErrors[index] = t("mcpService.toolTest.requiredHint", { name: missing.join(" / ") });
      valid = false;
    }
  });
  return valid;
}

defineExpose({
  validate: () => Promise.resolve(validateRows()),
  getArgs: () => ({ columns: form.tables.map(stripEmpty) }),
});
</script>

<template>
  <div class="flex flex-col gap-2.5">
    <div
      v-for="(entry, i) in form.tables"
      :key="i"
      class="flex flex-col gap-2 border border-[var(--ep-border-color-lighter)] rounded-lg p-2.5 bg-[var(--ep-fill-color-blank)] transition-colors hover:border-[var(--ep-border-color)]"
    >
      <div class="flex items-center justify-between">
        <span class="text-xs font-semibold text-[var(--ep-text-color-secondary)]">
          {{ t("mcpService.toolTest.columnRow", { n: i + 1 }) }}
        </span>
        <Button
          type="button"
          variant="ghost"
          size="icon-sm"
          :aria-label="t('common.delete')"
          :disabled="form.tables.length <= 1"
          class="text-destructive hover:text-destructive"
          @click="removeRow(i)"
          ><Trash2 aria-hidden="true"
        /></Button>
      </div>

      <el-select
        v-model="entry.data_source_id"
        :teleported="false"
        size="small"
        class="w-full"
        :placeholder="t('mcpService.toolTest.dataSourcePlaceholder')"
        filterable
        @change="onDsPicked(entry)"
      >
        <el-option v-for="ds in dataSources" :key="ds.id" :label="ds.name" :value="ds.id" />
      </el-select>

      <div class="flex gap-2">
        <el-select
          v-model="entry.schema"
          :teleported="false"
          size="small"
          :placeholder="t('mcpService.toolTest.schemaPlaceholder')"
          filterable
          clearable
          class="flex-1 min-w-0"
          :disabled="!entry.data_source_id"
          :loading="tableLoadingFor(entry)"
          @change="
            entry.table = '';
            entry.column = '';
            entry.description = '';
            entry.aliases = [];
          "
        >
          <el-option v-for="s in schemaOptionsFor(entry)" :key="s" :label="s" :value="s" />
        </el-select>

        <el-select
          :teleported="false"
          :model-value="tableIdFor(entry)"
          size="small"
          :placeholder="t('mcpService.toolTest.tablePlaceholder')"
          filterable
          clearable
          class="flex-1 min-w-0"
          :disabled="!entry.data_source_id"
          :loading="tableLoadingFor(entry)"
          @update:model-value="selectTable(entry, $event)"
          @change="onTablePickedForColumn(entry)"
        >
          <el-option
            v-for="table in tableOptionsFor(entry)"
            :key="table.id"
            :label="table.label"
            :value="table.id"
          />
        </el-select>
      </div>

      <el-select
        v-model="entry.column"
        :teleported="false"
        size="small"
        class="w-full"
        :placeholder="t('mcpService.toolTest.columnPlaceholder')"
        filterable
        clearable
        :disabled="!entry.data_source_id || !entry.table"
        :loading="columnLoadingFor(entry)"
        @change="onColumnPicked(entry)"
      >
        <el-option v-for="c in columnOptionsFor(entry)" :key="c" :label="c" :value="c" />
      </el-select>

      <el-input
        v-model="entry.description"
        size="small"
        type="textarea"
        :rows="2"
        maxlength="500"
        show-word-limit
        :placeholder="t('mcpService.toolTest.descriptionPlaceholder')"
      />
      <el-input-tag
        v-model="entry.aliases"
        size="small"
        class="w-full"
        :placeholder="t('mcpService.toolTest.aliasesPlaceholder')"
      />
      <p v-if="rowErrors[i]" class="tool-test-field-error">{{ rowErrors[i] }}</p>
    </div>

    <Button
      type="button"
      variant="outline"
      size="sm"
      class="w-full !border-dashed"
      :disabled="!canAddRow"
      @click="addRow"
      ><Plus aria-hidden="true" />
      {{ t("mcpService.toolTest.addRow") }}
    </Button>
  </div>
</template>
