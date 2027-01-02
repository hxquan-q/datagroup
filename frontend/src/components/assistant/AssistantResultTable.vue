<script setup lang="ts">
import { computed, nextTick, ref, useId, useTemplateRef, watch } from "vue";
import { ArrowDown, ArrowUp, ArrowUpDown, Copy, Download } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import { toast } from "vue-sonner";
import type { AssistantResult } from "~/api/assistantChat";
import ListToolbar from "~/components/common/ListToolbar.vue";
import CopyButton from "~/components/common/CopyButton.vue";
import { Button } from "~/components/ui/button";
import { Empty, EmptyDescription } from "~/components/ui/empty";
import { copyToClipboard } from "~/utils/clipboard";
import { downloadQueryResultCsv, queryResultToTsv } from "./queryResultExport";
import {
  cellText,
  filterRows,
  formatCell,
  nextSort,
  profileColumn,
  sortRows,
  type ResultSort,
} from "./queryResultTable";

interface Props {
  result: AssistantResult;
  labels: string[];
}

/** Results up to this many rows show completely. */
const COMPACT_ROWS = 12;

const props = defineProps<Props>();
const sort = ref<ResultSort>();
const keyword = ref("");
const { t, locale } = useI18n();
const regionId = useId();
const expanded = ref(false);
const toolbar = useTemplateRef<InstanceType<typeof ListToolbar>>("toolbar");
const region = useTemplateRef<HTMLDivElement>("region");
const toggle = useTemplateRef<{ $el: HTMLElement }>("toggle");
const profiles = computed(() => props.result.columns.map((_, i) => profileColumn(props.result, i)));
const scalar = computed(() => {
  const result = props.result;
  if (
    result.kind !== "metric" ||
    !result.evidence?.name?.trim() ||
    result.evidence.dimensions.length ||
    result.truncated ||
    result.columns.length !== 1 ||
    result.columns[0].toLowerCase() !== "metric_value" ||
    result.rows.length !== 1 ||
    !profiles.value[0].numeric
  )
    return;
  const row = result.rows[0];
  return { raw: cellText(row, 0), text: formatCell(row, 0, profiles.value[0], locale.value) };
});
const ordered = computed(() => sortRows(props.result, sort.value, locale.value));
const rows = computed(() => filterRows(ordered.value, profiles.value, keyword.value, locale.value));
const long = computed(() => rows.value.length > COMPACT_ROWS);
const noMatch = computed(() => props.result.rows.length > 0 && !rows.value.length);

watch(
  () => props.result,
  () => {
    sort.value = undefined;
    keyword.value = "";
    expanded.value = false;
  },
);
watch(rows, () => region.value?.scrollTo({ top: 0 }));

function focusFilter() {
  toolbar.value?.$el.querySelector("input").focus();
}

async function copyTable() {
  const copied = await copyToClipboard(
    queryResultToTsv({ columns: props.result.columns, rows: rows.value }),
  );
  if (copied) toast.success(t("common.copySuccess"));
  else toast.error(t("common.copyFailed"));
}

function ariaSort(column: number) {
  if (sort.value?.column !== column) return "none";
  return sort.value.direction === "asc" ? "ascending" : "descending";
}

function sortIcon(column: number) {
  if (sort.value?.column !== column) return ArrowUpDown;
  return sort.value.direction === "asc" ? ArrowUp : ArrowDown;
}

async function toggleRows() {
  expanded.value = !expanded.value;
  await nextTick();
  toggle.value?.$el.scrollIntoView({ block: "nearest" });
}
</script>

<template>
  <div class="grid min-w-0 justify-items-start gap-2">
    <div class="flex w-full flex-wrap items-center gap-x-3 gap-y-1">
      <ListToolbar
        v-if="result.rows.length > 1"
        ref="toolbar"
        v-model="keyword"
        class="min-w-0 flex-[1_1_160px] md:max-w-64"
        catalog
        :placeholder="t('assistantChat.filterRows')"
        @clear="focusFilter"
      />
      <dl v-if="scalar" class="min-w-0">
        <dt class="sr-only">{{ labels[0] }}</dt>
        <dd class="flex min-w-0 items-center gap-1.5">
          <span
            class="min-w-0 text-page font-semibold tabular-nums wrap-anywhere text-[var(--ink-heading)]"
            :title="scalar.raw"
            >{{ scalar.text }}</span
          >
          <CopyButton :text="scalar.raw" :label="t('assistantChat.copyMetricValue')" />
        </dd>
      </dl>
      <span
        role="status"
        class="text-xs text-[var(--ink-secondary)]"
        :class="{ 'sr-only': scalar }"
      >
        {{
          keyword.trim()
            ? t("assistantChat.matchedRows", { count: rows.length, total: result.rows.length })
            : t("assistantChat.returnedRows", { count: result.rows.length }, result.rows.length)
        }}
      </span>
      <div class="ms-auto flex items-center gap-3">
        <Button
          v-if="result.rows.length"
          type="button"
          variant="link"
          size="sm"
          :disabled="noMatch"
          @click="copyTable"
        >
          <Copy :size="16" :stroke-width="1.75" aria-hidden="true" />
          {{ t("assistantChat.copyTable") }}
        </Button>
        <Button
          type="button"
          variant="link"
          size="sm"
          :disabled="noMatch"
          @click="downloadQueryResultCsv({ ...result, rows })"
        >
          <Download :size="16" :stroke-width="1.75" aria-hidden="true" />
          {{ t("assistantChat.exportCsv") }}
        </Button>
      </div>
    </div>
    <p v-if="result.truncated" class="text-xs text-[var(--ink-secondary)]">
      {{ t("assistantChat.truncated") }}
    </p>
    <Empty v-if="noMatch" class="w-full py-4 md:py-4">
      <EmptyDescription>{{ t("assistantChat.noMatchingRows") }}</EmptyDescription>
    </Empty>
    <div
      v-else-if="rows.length && !scalar"
      :id="regionId"
      ref="region"
      class="result-table"
      :class="{ 'is-limited': long && !expanded }"
      tabindex="0"
      role="region"
      :aria-label="t('assistantChat.queryResult')"
    >
      <table>
        <thead>
          <tr>
            <th
              v-for="(column, i) in result.columns"
              :key="i"
              scope="col"
              :aria-sort="ariaSort(i)"
              :class="{ 'is-numeric': profiles[i].numeric }"
            >
              <button
                type="button"
                class="sort-button"
                :title="labels[i] === column ? undefined : column"
                @click="sort = nextSort(sort, i)"
              >
                <span class="min-w-0 wrap-anywhere">{{ labels[i] }}</span>
                <component :is="sortIcon(i)" :size="12" class="sort-icon" aria-hidden="true" />
              </button>
            </th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="(row, i) in rows" :key="i">
            <td
              v-for="(_, j) in result.columns"
              :key="j"
              :class="{ 'is-numeric': profiles[j].numeric, 'is-temporal': profiles[j].temporal }"
              :title="cellText(row, j) || undefined"
            >
              <span
                v-if="row[j] == null"
                class="cell-blank"
                role="img"
                :aria-label="t('assistantChat.cellNull')"
                :title="t('assistantChat.cellNull')"
                >—</span
              ><span v-else-if="row[j] === ''" class="cell-blank">{{
                t("assistantChat.cellEmpty")
              }}</span
              ><template v-else>{{ formatCell(row, j, profiles[j], locale) }}</template>
            </td>
          </tr>
        </tbody>
      </table>
    </div>
    <Button
      v-if="long"
      ref="toggle"
      type="button"
      variant="link"
      size="sm"
      :aria-expanded="expanded"
      :aria-controls="regionId"
      @click="toggleRows"
    >
      {{ expanded ? t("assistantChat.collapseRows") : t("assistantChat.expandRows") }}
    </Button>
  </div>
</template>

<style scoped>
.result-table {
  width: 100%;
  overflow: auto;
}
.result-table.is-limited {
  max-height: min(360px, 60vh);
}
.result-table:focus-visible {
  outline: 2px solid var(--ep-color-primary);
}
table {
  width: 100%;
  text-align: left;
  font-size: var(--font-size-support);
}
th,
td {
  padding: 4px 8px;
  border-bottom: 1px solid var(--ep-border-color-lighter);
  min-width: 72px;
  max-width: 192px;
  overflow-wrap: anywhere;
}
th {
  padding: 0;
  overflow-wrap: break-word;
}
.is-numeric {
  text-align: right;
  font-variant-numeric: tabular-nums;
}
td.is-numeric,
td.is-temporal {
  max-width: none;
  white-space: nowrap;
}
thead {
  position: sticky;
  top: 0;
  background: var(--ep-fill-color-light);
}
.sort-button {
  display: flex;
  width: 100%;
  min-height: 28px;
  align-items: center;
  gap: 4px;
  padding: 4px 8px;
  font-weight: inherit;
  text-align: inherit;
  cursor: pointer;
}
.is-numeric .sort-button {
  justify-content: flex-end;
}
.sort-button:hover {
  color: var(--brand-link);
}
.sort-button:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: -2px;
}
.sort-icon {
  flex: none;
  color: var(--ink-muted);
}
th:not([aria-sort="none"]) .sort-icon {
  color: var(--brand-link);
}
.cell-blank {
  color: var(--ink-muted);
}
</style>
