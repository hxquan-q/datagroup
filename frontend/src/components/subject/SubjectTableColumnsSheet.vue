<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import { useQuery } from "@tanstack/vue-query";
import { LoaderCircle, RefreshCw, Search } from "@lucide/vue";
import { getColumnValues, type ColumnValueVO } from "~/api/column";
import { normalizeError } from "~/api/error";
import { useTableColumns } from "~/composables/useDatasourceTables";
import { Button } from "~/components/ui/button";
import {
  Sheet,
  SheetContent,
  SheetDescription,
  SheetHeader,
  SheetTitle,
} from "~/components/ui/sheet";
import Empty from "~/components/ui/empty/Empty.vue";
import EmptyDescription from "~/components/ui/empty/EmptyDescription.vue";
import EmptyHeader from "~/components/ui/empty/EmptyHeader.vue";

const props = defineProps<{
  datasourceId: string;
  tableId: string;
  tableName: string;
  tableDescription?: string | null;
  open: boolean;
}>();
const emit = defineEmits<{ "update:open": [value: boolean] }>();

const { t } = useI18n();
const keyword = ref("");
const selectedColumn = ref("");

const sheetTableId = computed(() => (props.open ? props.tableId : ""));
const columnsQuery = useTableColumns(
  () => props.datasourceId,
  () => sheetTableId.value,
);
const columns = computed(() => columnsQuery.data.value ?? []);
const filteredColumns = computed(() => {
  const query = keyword.value.trim().toLocaleLowerCase();
  if (!query) return columns.value;
  return columns.value.filter((column) =>
    [column.name, column.column_type, column.description, ...(column.aliases ?? [])].some((text) =>
      text?.toLocaleLowerCase().includes(query),
    ),
  );
});
const activeColumn = computed(() =>
  columns.value.find((column) => (column.id ?? column.name) === selectedColumn.value),
);

const valuesQuery = useQuery({
  queryKey: computed(
    () => ["column-values", props.datasourceId, props.tableId, selectedColumn.value] as const,
  ),
  queryFn: ({ signal }) =>
    getColumnValues(
      props.datasourceId,
      props.tableId,
      selectedColumn.value,
      1,
      100,
      undefined,
      signal,
    ),
  enabled: computed(() => props.open && Boolean(selectedColumn.value)),
});
const values = computed(() => valuesQuery.data.value?.data ?? []);
const valuesFailed = computed(() => valuesQuery.isError.value && !valuesQuery.data.value);

watch(
  () => props.open,
  (open) => {
    if (open) return;
    keyword.value = "";
    selectedColumn.value = "";
  },
);
watch(
  () => props.tableId,
  () => {
    keyword.value = "";
    selectedColumn.value = "";
  },
);

function columnKey(column: { id?: string; name?: string }) {
  return column.id ?? column.name ?? "";
}
function selectColumn(column: { id?: string; name?: string }) {
  const key = columnKey(column);
  selectedColumn.value = selectedColumn.value === key ? "" : key;
}
function refresh() {
  if (selectedColumn.value) void valuesQuery.refetch();
  else void columnsQuery.refetch();
}
function valueErrorMessage(error: unknown) {
  const normalized = normalizeError(error);
  return normalized.message || t("common.loadFailed");
}
</script>

<template>
  <Sheet :open="open" @update:open="emit('update:open', $event)">
    <SheetContent
      class="flex w-full max-w-[720px] flex-col gap-0 overflow-hidden p-0 sm:max-w-[720px]"
    >
      <SheetHeader class="shrink-0 border-b border-[var(--stroke-default)] p-4 pr-12">
        <SheetTitle class="min-w-0 break-all font-mono">{{ tableName }}</SheetTitle>
        <SheetDescription>
          {{ tableDescription || t("subject.tableColumns.description") }}
        </SheetDescription>
      </SheetHeader>

      <div
        class="flex shrink-0 flex-wrap items-center gap-2 border-b border-[var(--stroke-default)] p-3"
      >
        <el-input
          v-model="keyword"
          clearable
          class="min-w-48 flex-1"
          :placeholder="t('subject.tableColumns.search')"
          :aria-label="t('subject.tableColumns.search')"
        >
          <template #prefix>
            <Search :size="15" :stroke-width="1.75" aria-hidden="true" />
          </template>
        </el-input>
        <Button
          type="button"
          variant="outline"
          size="icon"
          :aria-label="t('common.refresh')"
          :title="t('common.refresh')"
          :disabled="columnsQuery.isFetching.value || valuesQuery.isFetching.value"
          @click="refresh"
        >
          <LoaderCircle
            v-if="columnsQuery.isFetching.value || valuesQuery.isFetching.value"
            class="size-4 animate-spin"
            aria-hidden="true"
          />
          <RefreshCw v-else :size="16" :stroke-width="1.75" aria-hidden="true" />
        </Button>
      </div>

      <p
        class="shrink-0 border-b border-[var(--stroke-default)] px-4 py-2 text-xs text-[var(--ink-secondary)]"
      >
        {{ t("subject.tableColumns.rowPolicyNote") }}
      </p>

      <div class="min-h-0 flex-1 overflow-y-auto">
        <div
          v-if="columnsQuery.isError.value && !columns.length"
          class="flex flex-wrap items-center gap-2 p-4 text-sm"
          role="alert"
        >
          <span>{{ t("common.loadFailed") }}</span>
          <Button type="button" variant="outline" size="sm" @click="columnsQuery.refetch()">
            {{ t("common.refresh") }}
          </Button>
        </div>
        <div v-else-if="columnsQuery.isPending.value" class="grid gap-2 p-4" aria-busy="true">
          <div v-for="row in 6" :key="row" class="h-4 w-full animate-pulse rounded bg-muted" />
        </div>
        <Empty v-else-if="!filteredColumns.length" class="py-8">
          <EmptyHeader>
            <EmptyDescription>
              {{
                t(
                  keyword.trim()
                    ? "subject.tableColumns.noMatches"
                    : "subject.tableColumns.emptyList",
                )
              }}
            </EmptyDescription>
          </EmptyHeader>
        </Empty>
        <el-table
          v-else
          :data="filteredColumns"
          row-key="name"
          class="console-list-table w-full"
          :row-class-name="
            ({ row }) => (row.name === activeColumn?.name ? 'table-column-selected' : '')
          "
        >
          <!-- @vue-generic {import("~/api/column").TableColumnVO} -->
          <el-table-column :label="t('column.columnName')" min-width="170">
            <template #default="{ row }">
              <ListIdentityCell :label="row.name" :identifier="row.id" copyable-label />
            </template>
          </el-table-column>
          <el-table-column :label="t('column.type')" width="120">
            <template #default="{ row }">
              <span class="font-mono text-xs">{{ row.column_type || "—" }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('column.sections.primaryKey')" width="64" align="center">
            <template #default="{ row }">
              <StatusBadge v-if="row.primary_key" tone="neutral">{{
                t("column.sections.yes")
              }}</StatusBadge>
              <span v-else class="text-muted-foreground">—</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('common.description')" min-width="180">
            <template #default="{ row }">
              <ListCellText :value="row.description || null" />
            </template>
          </el-table-column>
          <el-table-column :label="t('common.actions')" width="88" align="right">
            <template #default="{ row }">
              <el-button link type="primary" size="small" @click="selectColumn(row)">
                {{ t("subject.tableColumns.viewValues") }}
              </el-button>
            </template>
          </el-table-column>
          <template #empty>
            <span />
          </template>
        </el-table>
      </div>

      <section
        v-if="activeColumn"
        class="flex max-h-[45%] shrink-0 flex-col border-t border-[var(--stroke-default)] bg-[var(--surface-subtle)]"
        :aria-label="t('subject.tableColumns.valuesTitle', { name: activeColumn.name })"
      >
        <header class="flex shrink-0 items-center justify-between gap-2 px-4 py-2">
          <h3 class="text-sm font-semibold text-[var(--ink-heading)]">
            {{ t("subject.tableColumns.valuesTitle", { name: activeColumn.name }) }}
          </h3>
          <el-button link type="primary" size="small" @click="selectColumn(activeColumn)">
            {{ t("common.close") }}
          </el-button>
        </header>
        <div class="min-h-0 flex-1 overflow-y-auto px-4 pb-3">
          <div v-if="valuesQuery.isPending.value" class="flex items-center gap-2 py-3 text-xs">
            <LoaderCircle class="size-4 animate-spin" aria-hidden="true" />
            {{ t("common.loading") }}
          </div>
          <div
            v-else-if="valuesFailed"
            class="flex flex-wrap items-center gap-2 py-2 text-xs"
            role="alert"
          >
            <span>{{ valueErrorMessage(valuesQuery.error.value) }}</span>
            <Button type="button" variant="outline" size="sm" @click="valuesQuery.refetch()">
              {{ t("common.refresh") }}
            </Button>
          </div>
          <p v-else-if="!values.length" class="py-2 text-xs text-[var(--ink-secondary)]">
            {{ t("subject.tableColumns.valuesEmpty") }}
          </p>
          <ul v-else class="flex flex-wrap gap-2 py-1">
            <li v-for="value in values as ColumnValueVO[]" :key="value.id">
              <el-tag size="small" :title="value.synonyms.join(', ')">{{ value.value }}</el-tag>
            </li>
          </ul>
        </div>
      </section>
    </SheetContent>
  </Sheet>
</template>

<style scoped>
:deep(.table-column-selected > td.ep-table__cell) {
  background: var(--brand-soft);
}
</style>
