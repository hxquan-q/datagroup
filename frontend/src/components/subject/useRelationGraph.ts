import { computed, nextTick, ref, shallowRef, watch } from "vue";
import { useI18n } from "vue-i18n";
import type { Node, Edge } from "@xyflow/vue";
import type { TableInfoVO } from "~/api/subject";
import type { TableRelationRecommendationVO, TableRelationVO } from "~/api/table-relation";
import { qualifiedTableName, qualifiedTableNameById } from "~/utils/table-name";
import { oneHopFocus } from "./relationGraphFocus";
import { nodeWidth, portId, useRelationGraphLayout, type RoutePass } from "./relationGraphLayout";
import { useRelationColumnMetadata } from "./useRelationColumnMetadata";

type EdgeKind = "confirmed" | "physical" | "inferred";

/** Edge colors by kind, in legend order. */
export const EDGE_KIND_COLORS = {
  physical: "var(--chart-teal)",
  inferred: "var(--chart-amber)",
  confirmed: "var(--chart-blue)",
} as const satisfies Record<EdgeKind, string>;
export interface GraphEdge {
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
export interface TableNodeData extends Record<string, unknown> {
  table: TableInfoVO;
  columns: string[];
  /** Whether the node renders its join-column rows; collapsed nodes show only the header. */
  expanded: boolean;
  sourcePorts: string[];
  targetPorts: string[];
}
type RelationNode = Node<TableNodeData, "table">;
/** Relations drawn by one edge: one column pair, or every pair of a table pair when aggregated. */
type RelationEdgeData = {
  relations: GraphEdge[];
  aggregated: boolean;
  /** Rows the edge runs straight down through. */
  route?: RoutePass[];
  /** Where the label sits on the last curve; edges without room for a label have none. */
  labelAt?: number;
};
type RelationFlowEdge = Edge<RelationEdgeData>;
/** An edge to draw; aggregated edges have empty columns and attach to the table header handles. */
type DrawnEdge = Pick<
  GraphEdge,
  "key" | "factTableId" | "factColumn" | "dimensionTableId" | "dimensionColumn"
> &
  RelationEdgeData;

export interface RelationGraphProps {
  subjectId: string;
  tables: TableInfoVO[];
  relations: TableRelationVO[];
  recommendations: TableRelationRecommendationVO[];
  loading?: boolean;
}

export function useRelationGraph(props: RelationGraphProps) {
  const { t } = useI18n();
  const selectedKey = ref("");
  const focusedTableId = ref("");
  const hoveredTableId = ref("");
  const focusedColumn = ref("");
  const focusedColumnTableId = ref("");
  const searchQuery = ref("");
  const showAllTables = ref(true);
  /** Edge kinds the user switched off in the legend. */
  const hiddenKinds = ref<Set<EdgeKind>>(new Set());
  const batchKeys = ref<Set<string>>(new Set());
  // Layout, highlighting and VueFlow replace model arrays rather than patching their entries.
  const flowNodes = shallowRef<RelationNode[]>([]);
  const flowEdges = shallowRef<RelationFlowEdge[]>([]);
  const layoutNonce = ref(0);
  const instance = ref<{ fitView: (options?: Record<string, unknown>) => unknown } | null>(null);

  function keyOf(x: {
    factTableId: string;
    factColumn: string;
    dimensionTableId: string;
    dimensionColumn: string;
  }) {
    return `${x.factTableId}|${x.factColumn}|${x.dimensionTableId}|${x.dimensionColumn}`;
  }
  /** Schema-qualified name of a table; `fallback`, then the id, when the table is not loaded. */
  function tableName(id: string, fallback?: string) {
    return qualifiedTableNameById(id, props.tables, fallback);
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
      factTableName: tableName(item.fact_table_id, item.fact_table_name),
      factColumn: item.fact_column,
      dimensionTableId: item.dimension_table_id,
      dimensionTableName: tableName(item.dimension_table_id, item.dimension_table_name),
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
        factTableName: tableName(item.fact_table_id, item.fact_table_name),
        factColumn: item.fact_column,
        dimensionTableId: item.dimension_table_id,
        dimensionTableName: tableName(item.dimension_table_id, item.dimension_table_name),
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
      if (hiddenKinds.value.has(edge.kind)) return false;
      const query = searchQuery.value.trim().toLowerCase();
      if (!query) return true;
      return (
        tableNameMatches(edge.factTableId, query) ||
        tableNameMatches(edge.dimensionTableId, query) ||
        edge.factColumn.toLowerCase().includes(query) ||
        edge.dimensionColumn.toLowerCase().includes(query)
      );
    }),
  );
  const visibleTableIds = computed(() => {
    const ids = new Set<string>();
    if (!searchQuery.value.trim()) {
      props.tables.forEach((table) => ids.add(table.id));
      return ids;
    }
    for (const table of props.tables) {
      if (tableMatches(table.id)) ids.add(table.id);
    }
    for (const edge of visibleEdges.value) {
      ids.add(edge.factTableId);
      ids.add(edge.dimensionTableId);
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
  const expandedTableIds = computed(() => pinnedNeighborhood.value?.tables ?? new Set<string>());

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
  /**
   * Columns of each table joining the focused table, in the order of the focused table's
   * rows, so a neighbor lists only what lines up with the focused table.
   */
  const focusJoinColumns = computed(() => {
    const focusId = pinnedNeighborhood.value ? focusedTableId.value : "";
    const result = new Map<string, string[]>();
    if (!focusId) return result;
    const order = tableColumns.value.get(focusId) || [];
    const rank = new Map<string, number>();
    for (const edge of displayEdges.value) {
      if (edge.factTableId === edge.dimensionTableId) continue;
      const outgoing = edge.factTableId === focusId;
      if (!outgoing && edge.dimensionTableId !== focusId) continue;
      const tableId = outgoing ? edge.dimensionTableId : edge.factTableId;
      const column = outgoing ? edge.dimensionColumn : edge.factColumn;
      const at = order.indexOf(outgoing ? edge.factColumn : edge.dimensionColumn);
      const key = `${tableId}|${column}`;
      rank.set(key, Math.min(rank.get(key) ?? at, at));
      const list = result.get(tableId) || [];
      if (!list.includes(column)) list.push(column);
      result.set(tableId, list);
    }
    result.forEach((list, tableId) =>
      list.sort((a, b) => (rank.get(`${tableId}|${a}`) ?? 0) - (rank.get(`${tableId}|${b}`) ?? 0)),
    );
    return result;
  });
  const columnMetadata = useRelationColumnMetadata(
    () => props.subjectId,
    () => [...tableColumns.value.keys()],
  );
  const shownKindEdges = computed(() =>
    relationEdges.value.filter((edge) => !hiddenKinds.value.has(edge.kind)),
  );
  const selectedEdge = computed(
    () => shownKindEdges.value.find((edge) => edge.key === selectedKey.value) || null,
  );
  const batchEdges = computed(() =>
    shownKindEdges.value.filter((edge) => batchKeys.value.has(edge.key) && edge.recommendation),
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

  function tableNameMatches(tableId: string, query: string) {
    const table = props.tables.find((item) => item.id === tableId);
    return Boolean(
      table &&
      (qualifiedTableName(table).toLowerCase().includes(query) ||
        (table.description || "").toLowerCase().includes(query)),
    );
  }
  function toggleKind(kind: EdgeKind) {
    const next = new Set(hiddenKinds.value);
    if (!next.delete(kind)) next.add(kind);
    hiddenKinds.value = next;
    clearFocus();
  }
  function tableMatches(tableId: string) {
    const query = searchQuery.value.trim().toLowerCase();
    if (!query) return true;
    const table = props.tables.find((item) => item.id === tableId);
    if (!table) return false;
    const columns = relationColumns.value.get(tableId) || [];
    return (
      qualifiedTableName(table).toLowerCase().includes(query) ||
      (table.description || "").toLowerCase().includes(query) ||
      columns.some((column) => column.toLowerCase().includes(query))
    );
  }
  function columnsFor(tableId: string) {
    return focusJoinColumns.value.get(tableId) || tableColumns.value.get(tableId) || [];
  }
  function isExpanded(tableId: string) {
    return expandedTableIds.value.has(tableId);
  }
  const { heightFor, layoutFor } = useRelationGraphLayout(columnsFor, isExpanded);
  /** The strongest kind among the relations: confirmed, then physical, then inferred. */
  function edgeKind(relations: GraphEdge[]): EdgeKind {
    if (relations.some((relation) => relation.kind === "confirmed")) return "confirmed";
    return relations.some((relation) => relation.kind === "physical") ? "physical" : "inferred";
  }
  function edgeLabel({ relations }: RelationEdgeData) {
    const [first] = relations;
    return relations.length > 1
      ? t("relation.aggregatedEdgeLabel", { count: relations.length })
      : `${first.factColumn} → ${first.dimensionColumn}`;
  }
  /** Rendered label width: 12px per CJK character, 7.3px per monospace character, plus padding. */
  function labelWidth(text: string) {
    let width = 12;
    for (const char of text) width += /[\u2e80-\uffff]/.test(char) ? 12 : 7.3;
    return width;
  }
  /**
   * With a table focused, one edge per column pair of its relations; relations between its
   * neighbors, or from a neighbor to the rest, are left out. Every other table pair gets one
   * edge attached to the table headers.
   */
  function drawnEdges(edges: GraphEdge[]) {
    const focusId = pinnedNeighborhood.value ? focusedTableId.value : "";
    const drawn: DrawnEdge[] = [];
    const tablePairs = new Map<string, DrawnEdge>();
    for (const edge of edges) {
      const { key, factTableId, factColumn, dimensionTableId, dimensionColumn } = edge;
      if (focusId && (factTableId === focusId || dimensionTableId === focusId)) {
        drawn.push({
          key,
          factTableId,
          factColumn,
          dimensionTableId,
          dimensionColumn,
          relations: [edge],
          aggregated: false,
        });
        continue;
      }
      if (focusId && (isExpanded(factTableId) || isExpanded(dimensionTableId))) continue;
      const pairKey = `table|${factTableId}|${dimensionTableId}`;
      const pair = tablePairs.get(pairKey);
      if (pair) {
        pair.relations.push(edge);
        continue;
      }
      const aggregated: DrawnEdge = {
        key: pairKey,
        factTableId,
        factColumn: "",
        dimensionTableId,
        dimensionColumn: "",
        relations: [edge],
        aggregated: true,
      };
      tablePairs.set(pairKey, aggregated);
      drawn.push(aggregated);
    }
    return drawn;
  }
  function rebuildLayout() {
    const tables = visibleTables.value;
    if (!tables.length) {
      flowNodes.value = [];
      flowEdges.value = [];
      return;
    }
    const edges = drawnEdges(displayEdges.value);
    const columnEdges = edges.filter((edge) => !edge.aggregated);
    const widths = new Map(edges.map((edge) => [edge.key, labelWidth(edgeLabel(edge))]));
    const { positions, routes, labelAt } = layoutFor(
      tables,
      edges,
      focusedTableId.value,
      (key) => widths.get(key) ?? 0,
    );
    flowNodes.value = tables.map((table, index) => ({
      id: table.id,
      type: "table",
      position: positions.get(table.id) ?? {
        x: (index % 5) * 290,
        y: Math.floor(index / 5) * 220,
      },
      width: nodeWidth,
      height: heightFor(table.id),
      draggable: true,
      selectable: true,
      data: {
        table,
        columns: columnsFor(table.id),
        expanded: isExpanded(table.id),
        sourcePorts: columnEdges
          .filter((edge) => edge.factTableId === table.id)
          .map((edge) => edge.factColumn),
        targetPorts: columnEdges
          .filter((edge) => edge.dimensionTableId === table.id)
          .map((edge) => edge.dimensionColumn),
      },
    }));
    flowEdges.value = edges.map((edge) =>
      makeFlowEdge(edge, routes.get(edge.key), labelAt.get(edge.key)),
    );
    applyVisualState();
    nextTick(centerGraph);
  }
  function makeFlowEdge(edge: DrawnEdge, route?: RoutePass[], labelAt?: number): RelationFlowEdge {
    const kind = edgeKind(edge.relations);
    return {
      id: edge.key,
      source: edge.factTableId,
      target: edge.dimensionTableId,
      sourceHandle: portId("source", edge.factTableId, edge.factColumn),
      targetHandle: portId("target", edge.dimensionTableId, edge.dimensionColumn),
      type: "routed",
      data: { relations: edge.relations, aggregated: edge.aggregated, route, labelAt },
      labelShowBg: true,
      labelBgPadding: [6, 3],
      labelBgStyle: { fill: "var(--surface-default)", fillOpacity: 0.92 },
      labelStyle: {
        fill: "var(--ink-secondary)",
        fontSize: 12,
        fontFamily: "var(--font-mono)",
      },
      style: {
        stroke: EDGE_KIND_COLORS[kind],
        strokeDasharray: kind === "inferred" ? "7 5" : undefined,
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
    const labelAll = flowEdges.value.length <= 24;
    flowEdges.value = flowEdges.value.map((edge) => {
      const data = edge.data;
      if (!data) return edge;
      const { relations } = data;
      const selected = relations.some((relation) => relation.key === selectedKey.value);
      const focusedHit = !focus || relations.some((relation) => focus.links.has(relation.key));
      const columnHit =
        !focusedColumn.value ||
        activeTableId.value !== focusedColumnTableId.value ||
        relations.some(
          (relation) =>
            (relation.factTableId === focusedColumnTableId.value &&
              relation.factColumn === focusedColumn.value) ||
            (relation.dimensionTableId === focusedColumnTableId.value &&
              relation.dimensionColumn === focusedColumn.value),
        );
      const active = focusedHit && columnHit;
      return {
        ...edge,
        label: selected || (labelAll && data.labelAt !== undefined) ? edgeLabel(data) : undefined,
        class: active ? "relation-edge" : "relation-edge relation-edge-dimmed",
        hidden: Boolean(
          pinned &&
          !showAllTables.value &&
          !relations.some((relation) => pinned.links.has(relation.key)),
        ),
        style: {
          ...edge.style,
          strokeWidth: selected ? 2.4 : focus && active ? 1.8 : 1.25,
          opacity: 1,
        },
      };
    });
  }
  function onInit(flow: { fitView: (options?: Record<string, unknown>) => unknown }) {
    instance.value = flow;
    nextTick(centerGraph);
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
  /**
   * A column-pair edge selects its relation. An aggregated edge focuses its fact table,
   * which expands both tables, and selects the relation when it holds only one.
   */
  function onEdgeClick(payload: { edge?: Edge }) {
    const data = payload.edge?.data as RelationEdgeData | undefined;
    if (!data?.relations.length) return;
    const [first] = data.relations;
    selectedKey.value = data.relations.length === 1 ? first.key : "";
    if (data.aggregated) pinTable(first.factTableId);
    else applyVisualState();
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
  function toggleBatch(edge: GraphEdge) {
    if (!edge.recommendation) return;
    const next = new Set(batchKeys.value);
    next.has(edge.key) ? next.delete(edge.key) : next.add(edge.key);
    batchKeys.value = next;
  }
  function clearBatch() {
    batchKeys.value = new Set();
  }
  /**
   * Fits the focused neighborhood, or the whole graph, without zooming out below a
   * readable scale; a larger graph stays pannable around its center.
   */
  function centerGraph() {
    if (!flowNodes.value.length) return;
    const pinned = pinnedNeighborhood.value;
    instance.value?.fitView({
      nodes: pinned ? [...pinned.tables].map((id) => ({ id })) : undefined,
      padding: "32px",
      minZoom: 0.5,
      maxZoom: 1,
      duration: 300,
    });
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
  watch(focusedTableId, () => {
    rebuildLayout();
  });
  watch(hoveredTableId, () => {
    applyVisualState();
  });

  return {
    columnMetadata,
    searchQuery,
    hiddenKinds,
    toggleKind,
    showAllTables,
    focusedTableId,
    focusedColumn,
    hoveredTableId,
    stats,
    visibleNodeCount,
    flowNodes,
    flowEdges,
    visibleTables,
    selectedEdge,
    batchEdges,
    batchKeys,
    tableName,
    toggleShowAll,
    resetView,
    relayout,
    clearFocus,
    onCanvasClick,
    onCanvasKeydown,
    onInit,
    onNodeClick,
    onEdgeClick,
    focusColumn,
    toggleBatch,
    clearBatch,
  };
}
