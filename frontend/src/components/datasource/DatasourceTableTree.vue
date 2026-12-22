<script setup lang="ts">
import { computed, nextTick, ref, useId, useTemplateRef, watch } from "vue";
import { useVirtualList } from "@vueuse/core";
import { ChevronRight, Search } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import type { TableInfoVO } from "~/api/tableinfo";

type TreeRow =
  | {
      kind: "group";
      key: string;
      schema: string;
      count: number;
      expanded: boolean;
      posinset: number;
      setsize: number;
    }
  | {
      kind: "table";
      key: string;
      schema: string;
      table: TableInfoVO;
      posinset: number;
      setsize: number;
    };

const ROW_HEIGHT = 28;
const rowHeightCss = `${ROW_HEIGHT}px`;

const props = defineProps<{ tables: TableInfoVO[]; active?: string }>();
const emit = defineEmits<{ select: [tableId: string] }>();
const { t } = useI18n();
const uid = useId();
const mobilePicker = useTemplateRef<HTMLSelectElement>("mobilePicker");
const keyword = ref("");
const collapsed = ref(new Set<string>());
const focusedIndex = ref(-1);

// 按传入顺序分组，排序由页面决定
const groups = computed(() => {
  const bySchema = new Map<string, TableInfoVO[]>();
  for (const table of props.tables) {
    const schema = table.schema || "—";
    const list = bySchema.get(schema);
    if (list) list.push(table);
    else bySchema.set(schema, [table]);
  }
  return [...bySchema.entries()].map(([schema, tables]) => ({ schema, tables }));
});

const searching = computed(() => keyword.value.trim().length > 0);

function matches(table: TableInfoVO, text: string) {
  const qualifiedName = table.schema ? `${table.schema}.${table.name}` : table.name;
  return [qualifiedName, table.description, ...(table.aliases ?? [])].some((value) =>
    value?.toLowerCase().includes(text),
  );
}

const visibleGroups = computed(() => {
  const text = keyword.value.trim().toLowerCase();
  if (!text) return groups.value;
  return groups.value
    .map((group) => ({ ...group, tables: group.tables.filter((table) => matches(table, text)) }))
    .filter((group) => group.tables.length);
});

const matchCount = computed(() =>
  visibleGroups.value.reduce((sum, group) => sum + group.tables.length, 0),
);
// Filtering the picker narrows the options, not the table currently open.
const visibleSelection = computed(() =>
  visibleGroups.value.some((group) => group.tables.some((table) => table.id === props.active))
    ? (props.active ?? "")
    : "",
);
const outsideFilter = computed(() => {
  if (!searching.value || !props.active || visibleSelection.value) return;
  return {
    count: matchCount.value,
    match: matchCount.value === 1 ? visibleGroups.value[0]?.tables[0] : undefined,
  };
});

const rows = computed<TreeRow[]>(() =>
  visibleGroups.value.flatMap((group, groupIndex) => {
    const expanded = searching.value || !collapsed.value.has(group.schema);
    const header: TreeRow = {
      kind: "group",
      key: `schema:${group.schema}`,
      schema: group.schema,
      count: group.tables.length,
      expanded,
      posinset: groupIndex + 1,
      setsize: visibleGroups.value.length,
    };
    if (!expanded) return [header];
    return [
      header,
      ...group.tables.map<TreeRow>((table, index) => ({
        kind: "table",
        key: table.id,
        schema: group.schema,
        table,
        posinset: index + 1,
        setsize: group.tables.length,
      })),
    ];
  }),
);

const { list, containerProps, wrapperProps } = useVirtualList(rows, {
  itemHeight: ROW_HEIGHT,
  overscan: 12,
});

const activeDescendant = computed(() =>
  rows.value[focusedIndex.value] ? `${uid}-row-${focusedIndex.value}` : undefined,
);

function scrollIntoView(index: number, center = false) {
  const container = containerProps.ref.value;
  if (!container) return;
  const top = index * ROW_HEIGHT;
  const bottom = top + ROW_HEIGHT;
  if (center) {
    if (top < container.scrollTop || bottom > container.scrollTop + container.clientHeight) {
      container.scrollTop = top - container.clientHeight / 2 + ROW_HEIGHT / 2;
    }
    return;
  }
  if (top < container.scrollTop) container.scrollTop = top;
  else if (bottom > container.scrollTop + container.clientHeight) {
    container.scrollTop = bottom - container.clientHeight;
  }
}

function focusRow(index: number) {
  if (!rows.value.length) return;
  focusedIndex.value = Math.min(Math.max(index, 0), rows.value.length - 1);
  scrollIntoView(focusedIndex.value);
}

function toggleGroup(schema: string) {
  const next = new Set(collapsed.value);
  if (next.has(schema)) next.delete(schema);
  else next.add(schema);
  collapsed.value = next;
}

function activate(row: TreeRow, index: number) {
  focusedIndex.value = index;
  if (row.kind === "group") {
    if (!searching.value) toggleGroup(row.schema);
    return;
  }
  emit("select", row.table.id);
}

function handleKeydown(event: KeyboardEvent) {
  const index = focusedIndex.value < 0 ? 0 : focusedIndex.value;
  const row = rows.value[index];
  if (!row) return;
  switch (event.key) {
    case "ArrowDown":
      focusRow(index + 1);
      break;
    case "ArrowUp":
      focusRow(index - 1);
      break;
    case "Home":
      focusRow(0);
      break;
    case "End":
      focusRow(rows.value.length - 1);
      break;
    case "ArrowRight":
      if (row.kind !== "group") return;
      if (row.expanded) focusRow(index + 1);
      else toggleGroup(row.schema);
      break;
    case "ArrowLeft":
      if (row.kind === "group") {
        if (row.expanded && !searching.value) toggleGroup(row.schema);
      } else {
        let parent = index - 1;
        while (parent > 0 && rows.value[parent]?.kind !== "group") parent--;
        focusRow(parent);
      }
      break;
    case "Enter":
    case " ":
      activate(row, index);
      break;
    default:
      return;
  }
  event.preventDefault();
}

function activeRowIndex() {
  return rows.value.findIndex((row) => row.kind === "table" && row.key === props.active);
}

function focusTree() {
  // Entering a single-select tree starts at its visible selection, not at a schema header.
  const selected = activeRowIndex();
  focusRow(selected >= 0 ? selected : 0);
}

// 把选中的表滚进可视区并作为键盘起点；选中的表在折叠的分组里时先展开该分组
async function syncToActive() {
  let index = activeRowIndex();
  if (index < 0 && !searching.value) {
    const schema = props.tables.find((table) => table.id === props.active)?.schema || "—";
    if (collapsed.value.has(schema)) {
      toggleGroup(schema);
      index = activeRowIndex();
    }
  }
  if (index < 0) return;
  focusedIndex.value = index;
  await nextTick();
  scrollIntoView(index, true);
}

// 只在选中项变化、树从空到有数据时同步；展开、折叠分组不把键盘焦点拉回选中的表
watch([() => props.active, () => rows.value.length > 0], syncToActive, { immediate: true });

// 行数变少（折叠、搜索、刷新）后，键盘焦点不能停在已不存在的行上
watch(
  () => rows.value.length,
  (length) => {
    if (focusedIndex.value >= length) focusedIndex.value = length - 1;
  },
);

// 搜索时从结果第一行开始；清空搜索后回到选中的表
watch(keyword, () => {
  if (!searching.value) return syncToActive();
  focusedIndex.value = -1;
  const container = containerProps.ref.value;
  if (container) container.scrollTop = 0;
});

function selectFromMobile(event: Event) {
  const select = event.target as HTMLSelectElement;
  const tableId = select.value;
  select.value = visibleSelection.value;
  if (tableId) emit("select", tableId);
}

function focusPicker() {
  const tree = containerProps.ref.value;
  if (tree?.clientHeight) tree.focus();
  else mobilePicker.value?.focus();
}

async function clearSearch(focus = true) {
  keyword.value = "";
  if (focus) {
    await nextTick();
    focusPicker();
  }
}

function openMatch() {
  const match = outsideFilter.value?.match;
  if (!match) return;
  focusPicker();
  emit("select", match.id);
}

defineExpose({ outsideFilter, clearSearch, openMatch });
</script>

<template>
  <nav class="table-tree" :aria-label="t('tableInfo.treeLabel')">
    <div class="tree-head">
      <el-input
        v-model="keyword"
        class="tree-search"
        :placeholder="t('tableInfo.treeSearchPlaceholder')"
        :aria-label="t('tableInfo.treeSearchPlaceholder')"
        clearable
      >
        <template #prefix><Search :size="15" :stroke-width="1.75" aria-hidden="true" /></template>
      </el-input>
      <p class="tree-caption" role="status">
        {{
          searching
            ? t("tableInfo.treeMatches", { count: matchCount })
            : t("tableInfo.treeSummary", { tables: tables.length, schemas: groups.length })
        }}
      </p>
    </div>

    <div
      v-show="rows.length"
      v-bind="containerProps"
      class="tree-scroll"
      role="tree"
      tabindex="0"
      :aria-label="t('tableInfo.treeLabel')"
      :aria-activedescendant="activeDescendant"
      @keydown="handleKeydown"
      @focus="focusTree"
    >
      <div v-bind="wrapperProps">
        <div
          v-for="{ data: row, index } in list"
          :id="`${uid}-row-${index}`"
          :key="row.key"
          role="treeitem"
          class="tree-row"
          :class="[
            `is-${row.kind}`,
            {
              'is-focused': index === focusedIndex,
              'is-active': row.kind === 'table' && row.key === active,
            },
          ]"
          :aria-level="row.kind === 'group' ? 1 : 2"
          :aria-posinset="row.posinset"
          :aria-setsize="row.setsize"
          :aria-expanded="row.kind === 'group' ? row.expanded : undefined"
          :aria-selected="row.kind === 'table' ? row.key === active : undefined"
          @click="activate(row, index)"
        >
          <template v-if="row.kind === 'group'">
            <ChevronRight
              class="tree-chevron"
              :class="{ 'is-open': row.expanded }"
              :size="14"
              :stroke-width="1.75"
              aria-hidden="true"
            />
            <span class="tree-schema">{{ row.schema }}</span>
            <span class="tree-count">{{ row.count }}</span>
          </template>
          <template v-else>
            <span
              class="tree-name"
              :title="
                row.table.description
                  ? `${row.table.name} · ${row.table.description}`
                  : row.table.name
              "
              >{{ row.table.name }}</span
            >
            <span v-if="row.table.description" class="tree-note">{{ row.table.description }}</span>
          </template>
        </div>
      </div>
    </div>
    <p v-if="!rows.length" class="tree-empty">{{ t("tableInfo.noMatch") }}</p>

    <label class="mobile-tree">
      <span>{{ t("tableInfo.selectTable") }}</span>
      <select
        ref="mobilePicker"
        :value="visibleSelection"
        :disabled="!matchCount"
        @change="selectFromMobile"
      >
        <option value="" disabled>{{ t("tableInfo.selectTable") }}</option>
        <optgroup v-for="group in visibleGroups" :key="group.schema" :label="group.schema">
          <option v-for="table in group.tables" :key="table.id" :value="table.id">
            {{ table.name }}
          </option>
        </optgroup>
      </select>
    </label>
  </nav>
</template>

<style scoped>
.table-tree {
  display: flex;
  min-width: 0;
  min-height: 0;
  flex-direction: column;
}

.tree-head {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 12px 12px 8px;
}

.tree-search :deep(.ep-input__wrapper) {
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-default);
  box-shadow: none;
  transition: border-color var(--xiaoai-motion);
}

.tree-search :deep(.ep-input__wrapper.is-focus) {
  border-color: var(--brand-primary);
  box-shadow: none;
}

.tree-caption,
.tree-empty {
  margin: 0;
  padding-inline: 2px;
  color: var(--ep-text-color-secondary);
  font-size: var(--font-size-support);
  font-variant-numeric: tabular-nums;
}

.tree-empty {
  padding: 8px 20px;
}

.tree-scroll {
  flex: 1;
  min-height: 0;
  padding: 0 8px 12px;
  outline: none;
}

.tree-row {
  display: flex;
  height: v-bind(rowHeightCss);
  align-items: center;
  gap: 6px;
  padding: 0 10px;
  border-radius: var(--radius-control);
  color: var(--ep-text-color-regular);
  cursor: pointer;
  font-size: var(--font-size-support);
  user-select: none;
}

.tree-row:hover:not(.is-active) {
  background: color-mix(in srgb, var(--surface-default) 70%, transparent);
}

.tree-scroll:focus-visible .tree-row.is-focused {
  outline: 2px solid var(--focus-ring);
  outline-offset: -2px;
}

.tree-row.is-table {
  padding-inline-start: 30px;
}

.tree-row.is-active {
  background: var(--brand-soft);
  color: var(--brand-link);
  font-weight: 600;
}

.tree-chevron {
  flex: none;
  color: var(--ep-text-color-secondary);
  transition: transform var(--xiaoai-motion);
}

.tree-chevron.is-open {
  transform: rotate(90deg);
}

.tree-schema {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  color: var(--ep-text-color-primary);
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.tree-count {
  font-family: var(--font-mono);
  flex: none;
  padding: 1px 6px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-pill);
  background: var(--surface-default);
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  font-variant-numeric: tabular-nums;
  line-height: 1.3;
}

.tree-name {
  font-family: var(--font-mono);
  flex: 0 1 auto;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.tree-note {
  flex: 1 1 0;
  min-width: 0;
  overflow: hidden;
  color: var(--ep-text-color-secondary);
  font-size: var(--font-size-support);
  font-weight: 400;
  text-align: end;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.tree-row.is-active .tree-note {
  color: var(--brand-link);
  opacity: 0.85;
}

.mobile-tree {
  display: none;
}

@media (width < 768px) {
  .tree-head {
    padding: 10px 12px 0;
  }

  .tree-scroll {
    display: none;
  }

  .tree-empty {
    padding: 4px 12px 0;
  }

  .mobile-tree {
    display: flex;
    align-items: center;
    gap: 10px;
    padding: 8px 12px;
    color: var(--ep-text-color-secondary);
    font-size: var(--font-size-support);
  }

  .mobile-tree select {
    flex: 1;
    min-width: 0;
    min-height: 44px;
    padding: 0 8px;
    border: 1px solid var(--stroke-default);
    border-radius: var(--radius-control);
    background: var(--ep-bg-color);
    color: var(--ep-text-color-primary);
    font: inherit;
    font-size: var(--font-size-body);
  }
}
</style>
