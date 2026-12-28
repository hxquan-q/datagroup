<script setup lang="ts">
import {
  Select,
  SelectTrigger,
  SelectValue,
  SelectItem,
  SelectContent,
} from "~/components/ui/select";
import { Input } from "~/components/ui/input";
import { Button } from "~/components/ui/button";
import { Empty, EmptyHeader, EmptyDescription } from "~/components/ui/empty";
import { useElementSize } from "@vueuse/core";
import { useI18n } from "vue-i18n";
import { RotateCcw, Sparkles } from "@lucide/vue";
import { Background, BaseEdge, Controls, MiniMap, VueFlow } from "@xyflow/vue";
import "@xyflow/vue/dist/style.css";
import type { TableRelationRecommendationVO, TableRelationVO } from "~/api/table-relation";
import RelationTableNode from "./RelationTableNode.vue";
import { relationColumnRoute } from "./relationTableRoute";
import { routedEdgePath } from "./relationGraphLayout";
import {
  EDGE_KIND_COLORS,
  useRelationGraph,
  type GraphEdge,
  type RelationGraphProps,
  type TableNodeData,
} from "./useRelationGraph";

const props = defineProps<RelationGraphProps & { editable: boolean; datasourceId: string }>();
const emit = defineEmits<{
  confirm: [item: TableRelationRecommendationVO];
  edit: [relation: TableRelationVO];
  batchConfirm: [items: TableRelationRecommendationVO[]];
}>();
const { t, te } = useI18n();

/** The 200px minimap would cover the graph that `fitView` spreads across a narrow canvas. */
const canvas = ref<HTMLElement | null>(null);
const { width: canvasWidth } = useElementSize(canvas);

/** Legend entries; each one toggles its edges on the canvas. */
const EDGE_KINDS = Object.entries(EDGE_KIND_COLORS).map(([key, color]) => ({
  key: key as keyof typeof EDGE_KIND_COLORS,
  color,
}));

const {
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
} = useRelationGraph(props);

function nodeData(data: unknown) {
  return data as TableNodeData;
}
function openColumn(tableId: string, column: string) {
  return relationColumnRoute(props.datasourceId, tableId, column);
}
function evidenceLabel(code: string) {
  return t(`relation.evidenceLabels.${code}`);
}

function edit(edge: GraphEdge) {
  const relation = props.relations.find(
    (row) =>
      row.fact_table_id === edge.factTableId &&
      row.fact_column === edge.factColumn &&
      row.dimension_table_id === edge.dimensionTableId &&
      row.dimension_column === edge.dimensionColumn,
  );
  if (props.editable && relation) emit("edit", relation);
}
function cardinalityLabel(value: string) {
  return te(`ontology.cardinalities.${value}`) ? t(`ontology.cardinalities.${value}`) : value;
}
function confirm(edge: GraphEdge) {
  if (props.editable && edge.recommendation) emit("confirm", edge.recommendation);
}
function confirmBatch() {
  if (!props.editable) return;
  emit(
    "batchConfirm",
    batchEdges.value.map((edge) => edge.recommendation!),
  );
  clearBatch();
}
</script>

<template>
  <div v-loading="loading ?? false" class="flex flex-col gap-4">
    <div
      class="flex flex-wrap items-center justify-between gap-x-4 gap-y-3 rounded-panel border border-[var(--ep-border-color-lighter)] bg-[var(--ep-bg-color)] px-4 py-3"
    >
      <div class="flex flex-wrap items-center gap-4 text-xs text-[var(--ep-text-color-secondary)]">
        <button
          v-for="kind in EDGE_KINDS"
          :key="kind.key"
          type="button"
          class="relation-kind-toggle"
          :aria-pressed="!hiddenKinds.has(kind.key)"
          :title="t('relation.toggleKind')"
          @click="toggleKind(kind.key)"
        >
          <i class="h-2.5 w-2.5 rounded-full" :style="{ background: kind.color }"></i
          >{{ t(`relation.graphKind.${kind.key}`) }} {{ stats[kind.key] }}
        </button>
      </div>
      <div class="relation-toolbar-actions flex flex-wrap items-center gap-2">
        <Input
          v-model="searchQuery"
          type="search"
          :aria-label="t('relation.searchTables')"
          :placeholder="t('relation.searchTables')"
          class="!w-48"
        />
        <Button
          type="button"
          variant="outline"
          size="sm"
          :disabled="!focusedTableId"
          @click="toggleShowAll"
          >{{ showAllTables ? t("relation.focusedOnly") : t("relation.showAll") }}</Button
        >
        <Button type="button" variant="outline" size="sm" @click="resetView"
          ><RotateCcw aria-hidden="true" />{{ t("relation.resetView") }}</Button
        >
        <Button type="button" variant="outline" size="sm" @click="relayout"
          ><Sparkles aria-hidden="true" />{{ t("relation.relayout") }}</Button
        >
      </div>
    </div>

    <div class="flex flex-col gap-4 xl:flex-row">
      <div
        ref="canvas"
        class="relation-canvas relative min-h-[620px] flex-1 overflow-hidden rounded-panel border border-[var(--ep-border-color-lighter)]"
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
            class="cursor-pointer rounded-full border border-[var(--ep-color-primary-light-5)] bg-[var(--ep-color-primary-light-9)] px-3 py-1 text-xs text-[var(--brand-link)] shadow-sm"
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
          <MiniMap v-if="canvasWidth >= 720" pannable zoomable class="relation-minimap" />
          <Controls position="bottom-left" />
          <template #edge-routed="edge">
            <BaseEdge
              :id="edge.id"
              v-bind="
                routedEdgePath(
                  edge.sourceX,
                  edge.sourceY,
                  edge.sourcePosition,
                  edge.targetX,
                  edge.targetY,
                  edge.targetPosition,
                  edge.data?.route,
                  edge.data?.labelAt,
                )
              "
              :label="edge.label"
              :label-style="edge.labelStyle"
              :label-show-bg="edge.labelShowBg"
              :label-bg-style="edge.labelBgStyle"
              :label-bg-padding="edge.labelBgPadding"
              :marker-end="edge.markerEnd"
              :style="edge.style"
            />
          </template>
          <template #node-table="{ data }">
            <RelationTableNode
              :data="nodeData(data)"
              :fields="columnMetadata.get(nodeData(data).table.id)"
              :focused-column="
                focusedTableId === nodeData(data).table.id ? focusedColumn : undefined
              "
              @focus-column="focusColumn"
            />
          </template>
        </VueFlow>
        <Empty v-if="!visibleTables.length && !loading"
          ><EmptyHeader
            ><EmptyDescription>{{ t("relation.emptyList") }}</EmptyDescription></EmptyHeader
          ></Empty
        >
      </div>

      <div
        class="w-full shrink-0 rounded-panel border border-[var(--ep-border-color-lighter)] bg-[var(--ep-bg-color)] p-4 xl:w-[350px]"
      >
        <div class="mb-3 flex items-center justify-between">
          <div class="font-semibold">{{ t("relation.inspector") }}</div>
          <StatusBadge v-if="selectedEdge" variant="tag">{{
            t(`relation.graphKind.${selectedEdge.kind}`)
          }}</StatusBadge>
        </div>
        <template v-if="selectedEdge">
          <div class="space-y-3 text-sm">
            <div class="rounded-lg bg-[var(--ep-fill-color-light)] p-3">
              <div class="text-xs text-[var(--ep-text-color-secondary)]">
                {{ t("relation.factTable") }}
              </div>
              <ListIdentityCell
                class="mt-1"
                :label="selectedEdge.factTableName"
                :identifier="selectedEdge.factColumn"
                :to="openColumn(selectedEdge.factTableId, selectedEdge.factColumn)"
              />
            </div>
            <div class="rounded-lg bg-[var(--ep-fill-color-light)] p-3">
              <div class="text-xs text-[var(--ep-text-color-secondary)]">
                {{ t("relation.dimensionTable") }}
              </div>
              <ListIdentityCell
                class="mt-1"
                :label="selectedEdge.dimensionTableName"
                :identifier="selectedEdge.dimensionColumn"
                :to="openColumn(selectedEdge.dimensionTableId, selectedEdge.dimensionColumn)"
              />
            </div>
            <div>
              <div class="text-xs text-[var(--ep-text-color-secondary)]">
                {{ t("relation.cardinality") }}
              </div>
              <Select
                v-if="editable && selectedEdge.recommendation"
                v-model="selectedEdge.recommendation.cardinality"
                ><SelectTrigger class="mt-1 w-full"><SelectValue /></SelectTrigger
                ><SelectContent
                  ><SelectItem
                    v-for="item in ['MANY_TO_ONE', 'ONE_TO_ONE', 'ONE_TO_MANY', 'MANY_TO_MANY']"
                    :key="item"
                    :value="item"
                    >{{ cardinalityLabel(item) }}</SelectItem
                  ></SelectContent
                ></Select
              >
              <StatusBadge v-else variant="tag" class="mt-1">{{
                cardinalityLabel(selectedEdge.cardinality)
              }}</StatusBadge>
            </div>
            <div v-if="selectedEdge.confidence" class="flex gap-4 text-xs">
              <span
                >{{ t("relation.confidence") }}:
                {{
                  te(`relation.confidenceLevels.${selectedEdge.confidence}`)
                    ? t(`relation.confidenceLevels.${selectedEdge.confidence}`)
                    : selectedEdge.confidence
                }}</span
              ><span>{{ t("relation.score") }}: {{ selectedEdge.score }}</span>
            </div>
            <div v-if="selectedEdge.evidence?.length" class="flex flex-wrap gap-1">
              <StatusBadge v-for="code in selectedEdge.evidence" :key="code" variant="tag">{{
                evidenceLabel(code)
              }}</StatusBadge>
            </div>
          </div>
          <div v-if="editable && selectedEdge.recommendation" class="mt-5 flex flex-col gap-2">
            <Button type="button" variant="outline" @click="confirm(selectedEdge)">{{
              t("relation.confirm")
            }}</Button>
            <Button type="button" variant="outline" @click="toggleBatch(selectedEdge)">{{
              batchKeys.has(selectedEdge.key) ? t("relation.removeBatch") : t("relation.addBatch")
            }}</Button>
          </div>
          <Button
            v-else-if="editable && selectedEdge.kind === 'confirmed'"
            type="button"
            variant="outline"
            class="mt-3"
            @click="edit(selectedEdge)"
          >
            {{ t("common.edit") }}
          </Button>
        </template>
        <Empty v-else
          ><EmptyHeader
            ><EmptyDescription>{{ t("relation.selectEdgeTip") }}</EmptyDescription></EmptyHeader
          ></Empty
        >
        <div v-if="editable" class="mt-5 border-t border-[var(--ep-border-color-lighter)] pt-4">
          <div class="mb-2 text-xs text-[var(--ep-text-color-secondary)]">
            {{ t("relation.batchTray", { count: batchEdges.length }) }}
          </div>
          <div class="flex gap-2">
            <Button
              type="button"
              variant="outline"
              size="sm"
              :disabled="!batchEdges.length"
              @click="confirmBatch"
              >{{ t("relation.batchConfirm", { count: batchEdges.length }) }}</Button><Button
              type="button"
              variant="outline"
              size="sm"
              :disabled="!batchEdges.length"
              @click="clearBatch"
              >{{ t("common.clear") }}</Button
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

.relation-kind-toggle {
  display: inline-flex;
  min-height: 26px;
  align-items: center;
  gap: 6px;
  padding: 0 8px;
  border: 1px solid transparent;
  border-radius: var(--radius-control);
  background: transparent;
  color: inherit;
  cursor: pointer;
}

.relation-kind-toggle:hover {
  border-color: var(--ep-border-color-lighter);
}

.relation-kind-toggle[aria-pressed="false"] {
  color: var(--ink-muted);
  text-decoration: line-through;
}

.relation-kind-toggle[aria-pressed="false"] i {
  opacity: 0.35;
}

.relation-kind-toggle:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: 1px;
}

@media (max-width: 767px) {
  .relation-kind-toggle {
    min-height: 44px;
  }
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
.relation-flow :deep(.relation-node-dimmed) {
  opacity: 0.22;
}
.relation-flow :deep(.relation-node-focused .table-node) {
  border-color: var(--brand-primary);
}
.relation-flow :deep(.relation-node-neighbor .table-node) {
  border-color: var(--stroke-strong);
}
.relation-flow :deep(.relation-edge-dimmed) {
  opacity: 0.22;
}
.relation-minimap {
  border: 1px solid var(--ep-border-color-lighter);
  border-radius: var(--radius-control);
  overflow: hidden;
}
</style>
