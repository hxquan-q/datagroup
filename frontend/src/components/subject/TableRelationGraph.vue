<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, shallowReactive, watch } from "vue";
import { useI18n } from "vue-i18n";
import { RotateCcw, Search, Sparkles } from "@lucide/vue";
import type { ElkNode } from "elkjs";
import ELK, { type ELK as ElkEngine } from "elkjs/lib/elk-api.js";
import workerUrl from "elkjs/lib/elk-worker.min.js?url";
import {
  Background,
  Controls,
  Handle,
  MiniMap,
  Position,
  VueFlow,
  type Node,
  type Edge,
} from "@xyflow/vue";
import "@xyflow/vue/dist/style.css";
import type { TableInfoVO } from "~/api/subject";
import type { TableColumnVO } from "~/api/column";
import type { TableRelationRecommendationVO, TableRelationVO } from "~/api/table-relation";
import { listRelationColumns } from "~/api/table-relation";
import { oneHopFocus } from "./relationGraphFocus";

type EdgeKind = "confirmed" | "physical" | "inferred";
interface GraphEdge {
  key: string;
  kind: EdgeKind;
  factTableId: string;
  factTableName: string;
  factColumn: string;
  dimensionTableId: string;
  dimensionTableName: string;
  dimensionColumn: string;
  cardinality: string;
  confidence?: string;
  score?: number;
  evidence?: string[];
  recommendation?: TableRelationRecommendationVO;
}
interface TableNodeData extends Record<string, unknown> {
  table: TableInfoVO;
  columns: string[];
  sourcePorts: string[];
  targetPorts: string[];
}
type RelationNode = Node<TableNodeData, "table">;
type RelationFlowEdge = Edge<{ relation: GraphEdge }>;

const props = defineProps<{
  subjectId: string;
  tables: TableInfoVO[];
  relations: TableRelationVO[];
  recommendations: TableRelationRecommendationVO[];
  loading?: boolean;
}>();
const emit = defineEmits<{
  confirm: [item: TableRelationRecommendationVO];
  batchConfirm: [items: TableRelationRecommendationVO[]];
}>();
const { t } = useI18n();

const nodeWidth = 240;
const headerHeight = 32;
const rowHeight = 26;
const selectedKey = ref("");
const focusedTableId = ref("");
const hoveredTableId = ref("");
const focusedColumn = ref("");
const focusedColumnTableId = ref("");
const searchQuery = ref("");
const showAllTables = ref(true);
const confirmedOnly = ref(false);
const batchKeys = ref<Set<string>>(new Set());
const flowNodes = ref<RelationNode[]>([]);
const flowEdges = ref<RelationFlowEdge[]>([]);
const layoutLoading = ref(false);
const layoutNonce = ref(0);
const instance = ref<{
  fitView: (options?: Record<string, unknown>) => unknown;
  setCenter?: (x: number, y: number, options?: Record<string, unknown>) => unknown;
} | null>(null);
let elkInstance: ElkEngine | undefined;
let layoutRun = 0;
onBeforeUnmount(() => {
  layoutRun += 1;
  elkInstance?.terminateWorker();
});

function keyOf(x: {
  factTableId: string;
  factColumn: string;
  dimensionTableId: string;
  dimensionColumn: string;
}) {
  return `${x.factTableId}|${x.factColumn}|${x.dimensionTableId}|${x.dimensionColumn}`;
}
function tableName(id: string) {
  return props.tables.find((table) => table.id === id)?.name || id.slice(0, 8);
}
const relationEdges = computed<GraphEdge[]>(() => {
  const rows: GraphEdge[] = props.relations.map((item) => ({
    key: keyOf({
      factTableId: item.fact_table_id,
      factColumn: item.fact_column,
      dimensionTableId: item.dimension_table_id,
      dimensionColumn: item.dimension_column,
    }),
    kind: "confirmed",
    factTableId: item.fact_table_id,
    factTableName: item.fact_table_name || tableName(item.fact_table_id),
    factColumn: item.fact_column,
    dimensionTableId: item.dimension_table_id,
    dimensionTableName: item.dimension_table_name || tableName(item.dimension_table_id),
    dimensionColumn: item.dimension_column,
    cardinality: item.cardinality || "MANY_TO_ONE",
  }));
  const confirmed = new Set(rows.map((item) => item.key));
  for (const item of props.recommendations) {
    const key = keyOf({
      factTableId: item.fact_table_id,
      factColumn: item.fact_column,
      dimensionTableId: item.dimension_table_id,
      dimensionColumn: item.dimension_column,
    });
    if (confirmed.has(key)) continue;
    rows.push({
      key,
      kind: item.source === "FOREIGN_KEY" ? "physical" : "inferred",
      factTableId: item.fact_table_id,
      factTableName: item.fact_table_name || tableName(item.fact_table_id),
      factColumn: item.fact_column,
      dimensionTableId: item.dimension_table_id,
      dimensionTableName: item.dimension_table_name || tableName(item.dimension_table_id),
      dimensionColumn: item.dimension_column,
      cardinality: item.cardinality || "MANY_TO_ONE",
      confidence: item.confidence,
      score: item.score,
      evidence: item.evidence,
      recommendation: item,
    });
  }
  return rows;
});
const visibleEdges = computed(() =>
  relationEdges.value.filter((edge) => {
    if (confirmedOnly.value && edge.kind !== "confirmed") return false;
    if (!searchQuery.value.trim()) return true;
    return tableMatches(edge.factTableId) || tableMatches(edge.dimensionTableId);
  }),
);
const visibleTableIds = computed(() => {
  const ids = new Set<string>();
  if (!searchQuery.value.trim()) {
    props.tables.forEach((table) => ids.add(table.id));
    return ids;
  }
  const directMatches = new Set<string>();
  for (const table of props.tables) {
    if (tableMatches(table.id)) directMatches.add(table.id);
  }
  directMatches.forEach((id) => ids.add(id));
  for (const edge of relationEdges.value) {
    if (directMatches.has(edge.factTableId)) {
      ids.add(edge.factTableId);
      ids.add(edge.dimensionTableId);
    }
    if (directMatches.has(edge.dimensionTableId)) {
      ids.add(edge.dimensionTableId);
      ids.add(edge.factTableId);
    }
  }
  return ids;
});
const visibleTables = computed(() =>
  props.tables.filter((table) => visibleTableIds.value.has(table.id)),
);
const displayEdges = computed(() =>
  visibleEdges.value.filter(
    (edge) =>
      visibleTableIds.value.has(edge.factTableId) &&
      visibleTableIds.value.has(edge.dimensionTableId),
  ),
);
const activeTableId = computed(() => hoveredTableId.value || focusedTableId.value);
const activeNeighborhood = computed(() => oneHopFocus(activeTableId.value, displayEdges.value));
const pinnedNeighborhood = computed(() => oneHopFocus(focusedTableId.value, displayEdges.value));
const columnMetadata = shallowReactive(new Map<string, Map<string, TableColumnVO>>());
const foreignKeys = computed(
  () =>
    new Set(
      props.recommendations
        .filter((item) => item.source === "FOREIGN_KEY")
        .map((item) => `${item.fact_table_id}|${item.fact_column}`),
    ),
);

const relationColumns = computed(() => {
  const result = new Map<string, string[]>();
  for (const edge of relationEdges.value) {
    for (const [tableId, column] of [
      [edge.factTableId, edge.factColumn],
      [edge.dimensionTableId, edge.dimensionColumn],
    ] as const) {
      const list = result.get(tableId) || [];
      if (!list.includes(column)) list.push(column);
      result.set(tableId, list);
    }
  }
  return result;
});
const tableColumns = computed(() => {
  const result = new Map<string, string[]>();
  for (const edge of displayEdges.value) {
    for (const [tableId, column] of [
      [edge.factTableId, edge.factColumn],
      [edge.dimensionTableId, edge.dimensionColumn],
    ] as const) {
      const list = result.get(tableId) || [];
      if (!list.includes(column)) list.push(column);
      result.set(tableId, list);
    }
  }
  return result;
});
watch(
  [() => props.subjectId, tableColumns],
  async ([subjectId, columnsByTable], previous, onCleanup) => {
    const controller = new AbortController();
    onCleanup(() => controller.abort());
    if (subjectId !== previous?.[0]) columnMetadata.clear();
    const pending = [...columnsByTable.keys()].filter((id) => !columnMetadata.has(id));
    async function load() {
      while (pending.length && !controller.signal.aborted) {
        const id = pending.shift()!;
        const columns = await listRelationColumns(subjectId, id, controller.signal).catch(
          () => undefined,
        );
        if (columns && !controller.signal.aborted)
          columnMetadata.set(id, new Map(columns.map((item) => [item.name, item])));
      }
    }
    await Promise.all(Array.from({ length: 4 }, load));
  },
  { immediate: true },
);
const selectedEdge = computed(
  () => relationEdges.value.find((edge) => edge.key === selectedKey.value) || null,
);
const batchEdges = computed(() =>
  relationEdges.value.filter((edge) => batchKeys.value.has(edge.key) && edge.recommendation),
);
const visibleNodeCount = computed(() => {
  const focused = pinnedNeighborhood.value?.tables;
  if (!focused || showAllTables.value) return visibleTables.value.length;
  return visibleTables.value.filter((table) => focused.has(table.id)).length;
});
const stats = computed(() => ({
  physical: relationEdges.value.filter((x) => x.kind === "physical").length,
  inferred: relationEdges.value.filter((x) => x.kind === "inferred").length,
  confirmed: relationEdges.value.filter((x) => x.kind === "confirmed").length,
}));

function tableMatches(tableId: string) {
  const query = searchQuery.value.trim().toLowerCase();
  if (!query) return true;
  const table = props.tables.find((item) => item.id === tableId);
  if (!table) return false;
  const columns = relationColumns.value.get(tableId) || [];
  return (
    table.name.toLowerCase().includes(query) ||
    (table.description || "").toLowerCase().includes(query) ||
    columns.some((column) => column.toLowerCase().includes(query))
  );
}
function columnsFor(tableId: string) {
  return tableColumns.value.get(tableId) || [];
}
function fieldMetadata(tableId: string, column: string) {
  return columnMetadata.get(tableId)?.get(column);
}
function heightFor(tableId: string) {
  return headerHeight + Math.max(1, columnsFor(tableId).length) * rowHeight + 2;
}
function encoded(value: string) {
  return value.replace(/[^a-zA-Z0-9_]/g, (char) => `_x${char.charCodeAt(0).toString(16)}`);
}
function portId(type: "source" | "target", tableId: string, column: string) {
  return `${type}-${tableId}-${encoded(column)}`;
}
function nodeData(data: unknown) {
  return data as TableNodeData;
}
function hasPort(data: unknown, column: string, type: "sourcePorts" | "targetPorts") {
  return (nodeData(data)[type] || []).includes(column);
}
function edgeColor(edge: GraphEdge) {
  return edge.kind === "confirmed"
    ? "var(--chart-blue)"
    : edge.kind === "physical"
      ? "var(--chart-teal)"
      : "var(--chart-amber)";
}
function evidenceLabel(code: string) {
  return t(`relation.evidenceLabels.${code}`);
}

function highestDegreeTable(edges: GraphEdge[]) {
  const degree = new Map<string, number>();
  for (const edge of edges) {
    degree.set(edge.factTableId, (degree.get(edge.factTableId) || 0) + 100);
    degree.set(edge.dimensionTableId, (degree.get(edge.dimensionTableId) || 0) + 1);
  }
  return [...degree.entries()].sort((a, b) => b[1] - a[1])[0]?.[0] || "";
}
function focusedRadialPositions(tables: TableInfoVO[], edges: GraphEdge[], focusId: string) {
  const positions = new Map<string, { x: number; y: number }>();
  const focus = tables.find((table) => table.id === focusId);
  if (!focus) return positions;
  positions.set(focusId, { x: -nodeWidth / 2, y: -heightFor(focusId) / 2 });
  const outgoing = [
    ...new Set(
      edges.filter((edge) => edge.factTableId === focusId).map((edge) => edge.dimensionTableId),
    ),
  ].filter((id) => id !== focusId);
  const incoming = [
    ...new Set(
      edges.filter((edge) => edge.dimensionTableId === focusId).map((edge) => edge.factTableId),
    ),
  ].filter((id) => id !== focusId && !outgoing.includes(id));
  const related = new Set([focusId, ...outgoing, ...incoming]);
  const placeColumn = (ids: string[], direction: 1 | -1) => {
    const perColumn = 7;
    for (let offset = 0; offset < ids.length; offset += perColumn) {
      const column = ids.slice(offset, offset + perColumn);
      const x = direction * (205 + (offset / perColumn) * 280) - (direction < 0 ? nodeWidth : 0);
      let y = -column.reduce((height, id) => height + heightFor(id) + 24, -24) / 2;
      for (const id of column) {
        positions.set(id, { x, y });
        y += heightFor(id) + 24;
      }
    }
  };
  placeColumn(outgoing, 1);
  placeColumn(incoming, -1);
  const rest = tables.filter((table) => !related.has(table.id));
  const perRow = 2;
  let y = Math.max(...[...positions].map(([id, position]) => position.y + heightFor(id))) + 56;
  for (let offset = 0; offset < rest.length; offset += perRow) {
    const row = rest.slice(offset, offset + perRow);
    row.forEach(({ id }, index) => {
      positions.set(id, { x: (index - (row.length - 1) / 2) * 272 - nodeWidth / 2, y });
    });
    y += Math.max(...row.map(({ id }) => heightFor(id))) + 24;
  }
  return positions;
}
async function rebuildLayout() {
  const run = ++layoutRun;
  layoutLoading.value = true;
  const tables = visibleTables.value;
  const edges = displayEdges.value;
  if (!tables.length) {
    flowNodes.value = [];
    flowEdges.value = [];
    layoutLoading.value = false;
    return;
  }
  try {
    const graph: ElkNode = {
      id: "root",
      layoutOptions: {
        "elk.algorithm": "force",
        "elk.force.model": "FRUCHTERMAN_REINGOLD",
        "elk.force.iterations": "450",
        "elk.force.repulsion": "1.2",
        "elk.force.temperature": "0.001",
        "elk.spacing.nodeNode": "24",
        "elk.separateConnectedComponents": "true",
        "elk.aspectRatio": "1.25",
      },

      children: tables.map((table) => {
        const columns = columnsFor(table.id);
        const sourcePorts = edges
          .filter((edge) => edge.factTableId === table.id)
          .map((edge) => edge.factColumn);
        const targetPorts = edges
          .filter((edge) => edge.dimensionTableId === table.id)
          .map((edge) => edge.dimensionColumn);
        return {
          id: table.id,
          width: nodeWidth,
          height: heightFor(table.id),
          ports: columns.flatMap((column) => [
            ...(sourcePorts.includes(column)
              ? [{ id: portId("source", table.id, column), properties: { side: "EAST" } }]
              : []),
            ...(targetPorts.includes(column)
              ? [{ id: portId("target", table.id, column), properties: { side: "WEST" } }]
              : []),
          ]),
        };
      }),
      edges: edges.map((edge) => ({
        id: edge.key,
        sources: [portId("source", edge.factTableId, edge.factColumn)],
        targets: [portId("target", edge.dimensionTableId, edge.dimensionColumn)],
      })),
    };
    const layoutTable =
      focusedTableId.value || (!searchQuery.value.trim() ? highestDegreeTable(edges) : "");
    let positions = layoutTable
      ? focusedRadialPositions(tables, edges, layoutTable)
      : new Map<string, { x: number; y: number }>();
    if (!positions.size) {
      elkInstance ??= new ELK({ workerUrl, algorithms: ["force"] });
      const result = await elkInstance.layout(graph);
      positions = new Map(
        (result.children || []).map((item) => [item.id, { x: item.x || 0, y: item.y || 0 }]),
      );
    }
    if (run !== layoutRun) return;
    flowNodes.value = tables.map((table, index) => {
      const layoutNode = positions.get(table.id);
      const columns = columnsFor(table.id);
      return {
        id: table.id,
        type: "table",
        position: {
          x: layoutNode?.x ?? (index % 5) * 290,
          y: layoutNode?.y ?? Math.floor(index / 5) * 220,
        },
        width: nodeWidth,
        height: heightFor(table.id),
        draggable: true,
        selectable: true,
        data: {
          table,
          columns,
          sourcePorts: edges
            .filter((edge) => edge.factTableId === table.id)
            .map((edge) => edge.factColumn),
          targetPorts: edges
            .filter((edge) => edge.dimensionTableId === table.id)
            .map((edge) => edge.dimensionColumn),
        },
      };
    });
    flowEdges.value = edges.map((edge) => makeFlowEdge(edge));
    applyVisualState();
    await nextTick();
    centerGraph();
  } catch {
    if (run !== layoutRun) return;
    flowNodes.value = tables.map((table, index) => ({
      id: table.id,
      type: "table",
      position: { x: (index % 5) * 300, y: Math.floor(index / 5) * 220 },
      width: nodeWidth,
      height: heightFor(table.id),
      data: {
        table,
        columns: columnsFor(table.id),
        sourcePorts: edges
          .filter((edge) => edge.factTableId === table.id)
          .map((edge) => edge.factColumn),
        targetPorts: edges
          .filter((edge) => edge.dimensionTableId === table.id)
          .map((edge) => edge.dimensionColumn),
      },
    }));
    flowEdges.value = edges.map((edge) => makeFlowEdge(edge));
    applyVisualState();
    await nextTick();
    centerGraph();
  } finally {
    if (run === layoutRun) layoutLoading.value = false;
  }
}
function makeFlowEdge(edge: GraphEdge): RelationFlowEdge {
  return {
    id: edge.key,
    source: edge.factTableId,
    target: edge.dimensionTableId,
    sourceHandle: portId("source", edge.factTableId, edge.factColumn),
    targetHandle: portId("target", edge.dimensionTableId, edge.dimensionColumn),
    type: "default",
    data: { relation: edge },
    label:
      relationEdges.value.length <= 24 ? `${edge.factColumn} → ${edge.dimensionColumn}` : undefined,
    labelShowBg: true,
    labelBgPadding: [6, 3],
    labelBgStyle: { fill: "var(--surface-default)", fillOpacity: 0.92 },
    labelStyle: {
      fill: "var(--ink-secondary)",
      fontSize: 10,
      fontFamily: "var(--font-mono)",
    },
    style: {
      stroke: edgeColor(edge),
      strokeWidth: selectedKey.value === edge.key ? 2.8 : 1.35,
      strokeDasharray: edge.kind === "inferred" ? "7 5" : undefined,
      opacity: 0.68,
    },
  };
}
function applyVisualState() {
  const focus = activeNeighborhood.value;
  const pinned = pinnedNeighborhood.value;
  flowNodes.value = flowNodes.value.map((node) => ({
    ...node,
    class:
      focus && !focus.tables.has(node.id)
        ? "relation-node relation-node-dimmed"
        : activeTableId.value === node.id
          ? "relation-node relation-node-focused"
          : focus
            ? "relation-node relation-node-neighbor"
            : "relation-node",
    hidden: Boolean(pinned && !showAllTables.value && !pinned.tables.has(node.id)),
  }));
  flowEdges.value = flowEdges.value.map((edge) => {
    const relation = edge.data?.relation;
    if (!relation) return edge;
    const focusedHit = !focus || focus.links.has(relation.key);
    const columnHit =
      !focusedColumn.value ||
      activeTableId.value !== focusedColumnTableId.value ||
      (relation.factTableId === focusedColumnTableId.value &&
        relation.factColumn === focusedColumn.value) ||
      (relation.dimensionTableId === focusedColumnTableId.value &&
        relation.dimensionColumn === focusedColumn.value);
    const active = focusedHit && columnHit;
    return {
      ...edge,
      label:
        selectedKey.value === relation.key || relationEdges.value.length <= 24
          ? `${relation.factColumn} → ${relation.dimensionColumn}`
          : undefined,
      class: active ? "relation-edge" : "relation-edge relation-edge-dimmed",
      hidden: Boolean(pinned && !showAllTables.value && !pinned.links.has(relation.key)),
      style: {
        ...edge.style,
        strokeWidth: selectedKey.value === relation.key ? 2.4 : focus && active ? 1.8 : 1.25,
        opacity: 1,
      },
    };
  });
}
function onInit(flow: {
  fitView: (options?: Record<string, unknown>) => unknown;
  setCenter?: (x: number, y: number, options?: Record<string, unknown>) => unknown;
}) {
  instance.value = flow;
}
function onNodeClick(payload: { node?: Node }) {
  if (payload.node) pinTable(payload.node.id);
}
function onCanvasKeydown(event: KeyboardEvent) {
  if (event.key !== "Enter" && event.key !== " ") return;
  if (!(event.target instanceof HTMLElement) || !event.target.matches(".vue-flow__node-table"))
    return;
  if (event.target.dataset.id) {
    event.preventDefault();
    hoveredTableId.value = "";
    pinTable(event.target.dataset.id);
  }
}
function pinTable(tableId: string) {
  focusedTableId.value = tableId;
  focusedColumn.value = "";
  focusedColumnTableId.value = "";
  applyVisualState();
}
function onEdgeClick(payload: { edge?: Edge }) {
  const edge = payload.edge;
  const relation =
    edge?.data && typeof edge.data === "object"
      ? (edge.data as { relation?: GraphEdge }).relation
      : undefined;
  if (relation) selectEdge(relation);
}
function onCanvasClick(event: MouseEvent) {
  if (event.target instanceof Element && event.target.matches(".vue-flow__pane")) clearFocus();
}
function clearFocus() {
  showAllTables.value = true;
  hoveredTableId.value = "";
  focusedTableId.value = "";
  focusedColumn.value = "";
  focusedColumnTableId.value = "";
  selectedKey.value = "";
  applyVisualState();
}
function focusColumn(tableId: string, column: string) {
  focusedTableId.value = tableId;
  const sameColumn = focusedColumnTableId.value === tableId && focusedColumn.value === column;
  focusedColumnTableId.value = sameColumn ? "" : tableId;
  focusedColumn.value = sameColumn ? "" : column;
  applyVisualState();
}
function selectEdge(edge: GraphEdge) {
  selectedKey.value = edge.key;
  applyVisualState();
}
function toggleBatch(edge: GraphEdge) {
  if (!edge.recommendation) return;
  const next = new Set(batchKeys.value);
  next.has(edge.key) ? next.delete(edge.key) : next.add(edge.key);
  batchKeys.value = next;
}
function clearBatch() {
  batchKeys.value = new Set();
}
function confirm(edge: GraphEdge) {
  if (edge.recommendation) emit("confirm", edge.recommendation);
}
function confirmBatch() {
  emit(
    "batchConfirm",
    batchEdges.value.map((edge) => edge.recommendation!),
  );
  clearBatch();
}
function centerGraph() {
  if (!flowNodes.value.length) return;
  const focused = focusedTableId.value
    ? flowNodes.value.find((node) => node.id === focusedTableId.value)
    : null;
  if (focused && instance.value?.setCenter) {
    instance.value.setCenter(
      focused.position.x + nodeWidth / 2,
      focused.position.y + heightFor(focused.id) / 2,
      { zoom: 0.68, duration: 300 },
    );
    return;
  }
  instance.value?.fitView({ padding: "32px", maxZoom: 0.85, duration: 300 });
}
function resetView() {
  centerGraph();
}
function toggleShowAll() {
  showAllTables.value = !showAllTables.value;
  applyVisualState();
}
function relayout() {
  layoutNonce.value += 1;
}

watch(
  [searchQuery, visibleTables, displayEdges, layoutNonce],
  ([query], previous) => {
    if (previous?.length && query !== previous[0]) clearFocus();
    rebuildLayout();
  },
  { immediate: true },
);
watch(hoveredTableId, () => {
  applyVisualState();
});
</script>

<template>
  <div class="flex flex-col gap-4" v-loading="loading ?? false">
    <div
      class="flex flex-col gap-3 rounded-panel border border-[var(--ep-border-color-lighter)] bg-[var(--ep-bg-color)] px-4 py-3 xl:flex-row xl:items-center xl:justify-between"
    >
      <div class="flex flex-wrap items-center gap-4 text-xs text-[var(--ep-text-color-secondary)]">
        <span class="font-medium text-[var(--ep-text-color-primary)]">{{
          t("relation.graphLegend")
        }}</span>
        <span class="inline-flex items-center gap-1.5"
          ><i class="h-2.5 w-2.5 rounded-full bg-[var(--chart-teal)]"></i
          >{{ t("relation.graphKind.physical") }} {{ stats.physical }}</span
        >
        <span class="inline-flex items-center gap-1.5"
          ><i class="h-2.5 w-2.5 rounded-full bg-[var(--chart-amber)]"></i
          >{{ t("relation.graphKind.inferred") }} {{ stats.inferred }}</span
        >
        <span class="inline-flex items-center gap-1.5"
          ><i class="h-2.5 w-2.5 rounded-full bg-[var(--chart-blue)]"></i
          >{{ t("relation.graphKind.confirmed") }} {{ stats.confirmed }}</span
        >
      </div>
      <div class="flex flex-wrap items-center gap-2">
        <el-input
          v-model="searchQuery"
          size="small"
          clearable
          :prefix-icon="Search"
          :placeholder="t('relation.searchTables')"
          class="w-56"
        />
        <el-button
          size="small"
          :type="confirmedOnly ? 'primary' : 'default'"
          plain
          @click="confirmedOnly = !confirmedOnly"
          >{{ t("relation.confirmedOnly") }}</el-button
        >
        <el-button size="small" :disabled="!focusedTableId" @click="toggleShowAll">{{
          showAllTables ? t("relation.focusedOnly") : t("relation.showAll")
        }}</el-button>
        <el-button size="small" :icon="RotateCcw" @click="resetView">{{
          t("relation.resetView")
        }}</el-button>
        <el-button
          size="small"
          type="primary"
          plain
          :icon="Sparkles"
          :loading="layoutLoading"
          @click="relayout"
          >{{ t("relation.relayout") }}</el-button
        >
      </div>
    </div>

    <div class="flex flex-col gap-4 xl:flex-row">
      <div
        class="relation-canvas relative min-h-[620px] flex-1 overflow-hidden rounded-panel border border-[var(--ep-border-color-lighter)]"
        v-loading="layoutLoading"
        @click.capture="onCanvasClick"
        @keydown.capture="onCanvasKeydown"
      >
        <div class="absolute left-4 top-4 z-10 flex max-w-[calc(100%-32px)] flex-wrap gap-2">
          <div
            class="rounded-full border border-[var(--ep-border-color-lighter)] bg-[var(--ep-bg-color)]/90 px-3 py-1 text-xs text-[var(--ep-text-color-secondary)] shadow-sm"
          >
            {{ visibleNodeCount }}/{{ tables.length }} {{ t("relation.graphTables") }}
          </div>
          <button
            v-if="focusedTableId"
            class="cursor-pointer rounded-full border border-[var(--ep-color-primary-light-5)] bg-[var(--ep-color-primary-light-9)] px-3 py-1 text-xs text-[var(--ep-color-primary)] shadow-sm"
            @click="clearFocus"
          >
            {{ tableName(focusedTableId)
            }}<template v-if="focusedColumn"> · {{ focusedColumn }}</template> ×
          </button>
        </div>
        <VueFlow
          v-model:nodes="flowNodes"
          v-model:edges="flowEdges"
          class="relation-flow"
          :min-zoom="0.08"
          :max-zoom="2.5"
          :nodes-draggable="true"
          :nodes-connectable="false"
          :elements-selectable="true"
          :pan-on-drag="true"
          :zoom-on-scroll="true"
          :zoom-on-pinch="true"
          :select-nodes-on-drag="false"
          @init="onInit"
          @node-click="onNodeClick"
          @node-mouse-enter="hoveredTableId = $event.node.id"
          @node-mouse-leave="hoveredTableId = ''"
          @edge-click="onEdgeClick"
        >
          <Background :gap="18" :size="1" color="var(--stroke-strong)" />
          <MiniMap pannable zoomable class="relation-minimap" />
          <Controls position="bottom-right" />
          <template #node-table="{ data }">
            <div class="table-node">
              <div class="table-node-header">
                <span class="table-name" :title="nodeData(data).table.name">
                  {{ nodeData(data).table.name }}
                </span>
                <span
                  class="field-count"
                  :aria-label="
                    t('relation.joinColumnCount', { count: nodeData(data).columns.length })
                  "
                >
                  {{ nodeData(data).columns.length }}
                </span>
              </div>
              <div v-if="nodeData(data).columns.length" class="table-column-list">
                <div
                  v-for="column in nodeData(data).columns"
                  :key="column"
                  class="table-column-row"
                  :class="{
                    'table-column-active':
                      focusedColumn === column && focusedTableId === nodeData(data).table.id,
                  }"
                  @click.stop="focusColumn(nodeData(data).table.id, column)"
                >
                  <Handle
                    v-if="hasPort(data, column, 'targetPorts')"
                    :id="portId('target', nodeData(data).table.id, column)"
                    type="target"
                    :position="Position.Left"
                    class="field-handle field-handle-left"
                  />
                  <Handle
                    v-if="hasPort(data, column, 'sourcePorts')"
                    :id="portId('source', nodeData(data).table.id, column)"
                    type="source"
                    :position="Position.Right"
                    class="field-handle field-handle-right"
                  />
                  <span class="column-name" :title="column">{{ column }}</span>
                  <span
                    v-if="fieldMetadata(nodeData(data).table.id, column)?.primary_key"
                    class="key-badge"
                    >PK</span
                  >
                  <span
                    v-if="foreignKeys.has(`${nodeData(data).table.id}|${column}`)"
                    class="key-badge"
                    >FK</span
                  >
                  <span
                    class="column-type"
                    :title="fieldMetadata(nodeData(data).table.id, column)?.column_type"
                  >
                    {{ fieldMetadata(nodeData(data).table.id, column)?.column_type }}
                  </span>
                </div>
              </div>
              <div v-else class="table-no-columns">{{ t("relation.noJoinColumns") }}</div>
            </div>
          </template>
        </VueFlow>
        <el-empty
          v-if="!visibleTables.length && !loading"
          :description="t('relation.emptyList')"
          :image-size="90"
        />
      </div>

      <div
        class="w-full shrink-0 rounded-panel border border-[var(--ep-border-color-lighter)] bg-[var(--ep-bg-color)] p-4 xl:w-[350px]"
      >
        <div class="mb-3 flex items-center justify-between">
          <div class="font-semibold">{{ t("relation.inspector") }}</div>
          <el-tag
            v-if="selectedEdge"
            :type="
              selectedEdge.kind === 'physical'
                ? 'success'
                : selectedEdge.kind === 'confirmed'
                  ? 'primary'
                  : 'warning'
            "
            size="small"
            >{{ t(`relation.graphKind.${selectedEdge.kind}`) }}</el-tag
          >
        </div>
        <template v-if="selectedEdge">
          <div class="space-y-3 text-sm">
            <div class="rounded-lg bg-[var(--ep-fill-color-light)] p-3">
              <div class="text-xs text-[var(--ep-text-color-secondary)]">
                {{ t("relation.factTable") }}
              </div>
              <div class="mt-1 font-medium">{{ selectedEdge.factTableName }}</div>
              <code class="text-xs">{{ selectedEdge.factColumn }}</code>
            </div>
            <div class="rounded-lg bg-[var(--ep-fill-color-light)] p-3">
              <div class="text-xs text-[var(--ep-text-color-secondary)]">
                {{ t("relation.dimensionTable") }}
              </div>
              <div class="mt-1 font-medium">{{ selectedEdge.dimensionTableName }}</div>
              <code class="text-xs">{{ selectedEdge.dimensionColumn }}</code>
            </div>
            <div>
              <div class="text-xs text-[var(--ep-text-color-secondary)]">
                {{ t("relation.cardinality") }}
              </div>
              <el-select
                v-if="selectedEdge.recommendation"
                v-model="selectedEdge.recommendation.cardinality"
                size="small"
                class="mt-1 w-full"
                ><el-option
                  v-for="item in ['MANY_TO_ONE', 'ONE_TO_ONE', 'ONE_TO_MANY', 'MANY_TO_MANY']"
                  :key="item"
                  :label="item"
                  :value="item"
              /></el-select>
              <el-tag v-else size="small" class="mt-1">{{ selectedEdge.cardinality }}</el-tag>
            </div>
            <div v-if="selectedEdge.confidence" class="flex gap-4 text-xs">
              <span>{{ t("relation.confidence") }}: {{ selectedEdge.confidence }}</span
              ><span>{{ t("relation.score") }}: {{ selectedEdge.score }}</span>
            </div>
            <div v-if="selectedEdge.evidence?.length" class="flex flex-wrap gap-1">
              <el-tag
                v-for="code in selectedEdge.evidence"
                :key="code"
                size="small"
                effect="plain"
                >{{ evidenceLabel(code) }}</el-tag
              >
            </div>
          </div>
          <div v-if="selectedEdge.recommendation" class="mt-5 flex flex-col gap-2">
            <el-button plain @click="confirm(selectedEdge)">{{ t("relation.confirm") }}</el-button>
            <el-button @click="toggleBatch(selectedEdge)">{{
              batchKeys.has(selectedEdge.key) ? t("relation.removeBatch") : t("relation.addBatch")
            }}</el-button>
          </div>
        </template>
        <el-empty v-else :description="t('relation.selectEdgeTip')" :image-size="86" />
        <div class="mt-5 border-t border-[var(--ep-border-color-lighter)] pt-4">
          <div class="mb-2 text-xs text-[var(--ep-text-color-secondary)]">
            {{ t("relation.batchTray", { count: batchEdges.length }) }}
          </div>
          <div class="flex gap-2">
            <el-button size="small" :disabled="!batchEdges.length" @click="confirmBatch">{{
              t("relation.batchConfirm", { count: batchEdges.length })
            }}</el-button><el-button
              size="small"
              :disabled="!batchEdges.length"
              @click="clearBatch"
              >{{ t("common.clear") }}</el-button
            >
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.relation-canvas {
  background: var(--surface-canvas);
}
.relation-flow {
  min-height: 620px;
  color: var(--ink-primary);
  --xy-background-color: var(--surface-canvas);
  --xy-minimap-background-color: var(--surface-default);
  --xy-minimap-node-background-color: var(--stroke-strong);
}
.relation-flow :deep(.vue-flow__node) {
  transition: transform 240ms ease;
}
.table-node {
  width: 100%;
  height: 100%;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-default);
}
.table-node-header {
  display: flex;
  align-items: center;
  gap: 8px;
  height: 32px;
  padding-inline: 8px;
  border-bottom: 1px solid var(--stroke-default);
  border-radius: calc(var(--radius-control) - 1px) calc(var(--radius-control) - 1px) 0 0;
  background: var(--surface-canvas);
}
.table-name {
  overflow: hidden;
  color: var(--ink-primary);
  font-size: var(--font-size-body);
  font-weight: 700;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.field-count {
  margin-left: auto;
  padding-inline: 4px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  color: var(--ink-secondary);
  font: var(--font-size-support) var(--font-mono);
}
.table-column-list {
  position: relative;
}
.table-column-row {
  position: relative;
  display: flex;
  align-items: center;
  gap: 4px;
  height: 26px;
  padding-inline: 8px;
  color: var(--ink-primary);
  cursor: pointer;
  font: var(--font-size-support) var(--font-mono);
}
.table-column-row + .table-column-row {
  border-top: 1px solid var(--stroke-default);
}
.table-column-row:hover,
.table-column-active {
  background: var(--brand-soft);
  color: var(--brand-primary);
}
.column-name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.column-type {
  max-width: 40%;
  margin-left: auto;
  overflow: hidden;
  color: var(--ink-secondary);
  text-align: right;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.key-badge {
  padding-inline: 2px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  color: var(--ink-secondary);
  font-size: 11px;
}
.table-no-columns {
  padding: 4px 8px;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}
.field-handle {
  width: 7px;
  height: 7px;
  border: 1px solid var(--surface-default);
  background: var(--ink-secondary);
  opacity: 0.9;
}
.field-handle-left {
  left: -4px;
}
.field-handle-right {
  right: -4px;
}
.relation-flow :deep(.relation-node-dimmed) {
  opacity: 0.22;
}
.relation-flow :deep(.relation-node-focused) .table-node {
  border-color: var(--brand-primary);
}
.relation-flow :deep(.relation-node-neighbor) .table-node {
  border-color: var(--stroke-strong);
}
.relation-flow :deep(.relation-edge-dimmed) {
  opacity: 0.22;
}
.relation-minimap {
  border: 1px solid var(--ep-border-color-lighter);
  border-radius: 8px;
  overflow: hidden;
}
</style>
