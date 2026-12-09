<script setup lang="ts">
import { computed, nextTick, shallowRef, watch } from "vue";
import { useI18n } from "vue-i18n";
import { Background, BaseEdge, Controls, Handle, MarkerType, Position, VueFlow } from "@xyflow/vue";
import type { Edge, Node } from "@xyflow/vue";
import "@xyflow/vue/dist/style.css";
import type { Concept, ConceptRelation } from "~/api/ontology";
import { conceptEdgeHandles, conceptEdgeLanes, conceptNeighborhood } from "./conceptGraphLogic";
import { nodeWidth, useRelationGraphLayout } from "./relationGraphLayout";

/** Rendered height of a concept node: name and code lines plus padding. */
const nodeHeight = 64;

const props = defineProps<{ concepts: Concept[]; relations: ConceptRelation[]; focus: string }>();
const emit = defineEmits<{ focus: [id: string] }>();
const { t } = useI18n();
const symbols = { ONE_TO_ONE: "1:1", ONE_TO_MANY: "1:N", MANY_TO_ONE: "N:1", MANY_TO_MANY: "N:M" };
const neighborhood = computed(() =>
  props.focus ? conceptNeighborhood(props.focus, props.relations) : null,
);
const visible = computed(() =>
  props.concepts.filter(({ id }) => !neighborhood.value || neighborhood.value.nodeIds.has(id)),
);
const links = computed(() =>
  props.relations.filter(({ id }) => !neighborhood.value || neighborhood.value.edgeIds.has(id)),
);
const fields = new Map<string, string>();
const { layoutFor } = useRelationGraphLayout((id) => [fields.get(id) ?? ""]);
// VueFlow replaces the model array; keep node objects in the library's original type.
const nodes = shallowRef<Node[]>([]);
const nodePositions = computed(
  () => new Map(nodes.value.map(({ id, position }) => [id, position])),
);
const lanes = computed(() => conceptEdgeLanes(links.value));
const edges = computed<Edge[]>(() =>
  links.value.map((relation) => ({
    id: relation.id,
    source: relation.from_concept_id,
    target: relation.to_concept_id,
    ...conceptEdgeHandles(
      nodePositions.value.get(relation.from_concept_id),
      nodePositions.value.get(relation.to_concept_id),
      { width: nodeWidth, height: nodeHeight },
      Boolean(props.focus),
    ),
    type: lanes.value.get(relation.id) ? "parallel" : "default",
    label: symbols[relation.cardinality],
    markerEnd: MarkerType.ArrowClosed,
    style: { stroke: "var(--brand-primary)" },
    labelStyle: { fill: "var(--ink-primary)", fontWeight: 600 },
    labelBgStyle: { fill: "var(--surface-default)" },
  })),
);
let graph: { fitView: (options?: Record<string, unknown>) => unknown } | undefined;

function onInit(instance: typeof graph) {
  graph = instance;
}

function parallelGeometry(
  id: string,
  sourceX: number,
  sourceY: number,
  targetX: number,
  targetY: number,
) {
  const length = Math.hypot(targetX - sourceX, targetY - sourceY) || 1;
  const offset = (lanes.value.get(id) ?? 0) * 56;
  const midX = (sourceX + targetX) / 2;
  const midY = (sourceY + targetY) / 2;
  const x = midX - ((targetY - sourceY) / length) * offset;
  const y = midY + ((targetX - sourceX) / length) * offset;
  return {
    path: `M ${sourceX} ${sourceY} Q ${x} ${y} ${targetX} ${targetY}`,
    labelX: (midX + x) / 2,
    labelY: (midY + y) / 2,
  };
}

watch(
  [visible, links, () => props.focus],
  async ([items, itemsLinks, focus], _old, onCleanup) => {
    let current = true;
    onCleanup(() => {
      current = false;
    });
    fields.clear();
    items.forEach((item) => fields.set(item.id, item.primary_key_column));
    const layoutEdges = itemsLinks.map((item) => ({
      factTableId: item.from_concept_id,
      dimensionTableId: item.to_concept_id,
      factColumn: fields.get(item.from_concept_id) ?? "",
      dimensionColumn: fields.get(item.to_concept_id) ?? "",
      key: item.id,
    }));
    const positions = layoutFor(items, layoutEdges, focus).positions;
    nodes.value = items.map((item, index) => ({
      id: item.id,
      type: "concept",
      data: { name: item.name, code: item.code },
      position: positions.get(item.id) ?? { x: (index % 3) * 280, y: Math.floor(index / 3) * 120 },
      class: item.id === focus ? "concept-focus" : "",
    }));
    await nextTick();
    if (current) await graph?.fitView({ padding: "32px", maxZoom: 1 });
  },
  { immediate: true },
);
</script>

<template>
  <div class="concept-canvas" :aria-label="t('ontology.graph')">
    <VueFlow
      id="concept-relations"
      v-model:nodes="nodes"
      :edges="edges"
      :nodes-connectable="false"
      :nodes-focusable="false"
      :elements-selectable="false"
      :delete-key-code="null"
      :min-zoom="0.15"
      :max-zoom="2"
      fit-view-on-init
      @init="onInit"
    >
      <Background :gap="18" :size="1" color="var(--stroke-strong)" />
      <Controls position="bottom-right" />
      <template #edge-parallel="edge">
        <BaseEdge
          v-bind="parallelGeometry(edge.id, edge.sourceX, edge.sourceY, edge.targetX, edge.targetY)"
          :label="edge.label"
          :label-style="edge.labelStyle"
          :label-bg-style="edge.labelBgStyle"
          :marker-end="edge.markerEnd"
          :style="edge.style"
        />
      </template>
      <template #node-concept="{ id, data }">
        <div class="concept-node" :title="String(data.name)">
          <template
            v-for="side in [Position.Left, Position.Right, Position.Top, Position.Bottom]"
            :key="side"
          >
            <Handle :id="side" type="target" :position="side" />
            <Handle :id="side" type="source" :position="side" />
          </template>
          <button
            type="button"
            class="nodrag grid min-w-0 gap-1 text-start"
            @click="emit('focus', id)"
          >
            <span class="truncate font-semibold">{{ data.name }}</span>
            <code class="truncate text-xs text-[var(--ink-secondary)]" :title="String(data.code)">{{
              data.code
            }}</code>
          </button>
        </div>
      </template>
    </VueFlow>
  </div>
</template>

<style scoped>
.concept-canvas {
  flex: 1 1 0;
  min-height: 180px;
  overflow: hidden;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-canvas);
  color: var(--ink-primary);
  --xy-background-color: var(--surface-canvas);
  --xy-controls-button-background-color: var(--surface-default);
  --xy-controls-button-color: var(--ink-primary);
  --xy-controls-button-border-color: var(--stroke-default);
}
.concept-node {
  display: grid;
  width: v-bind("nodeWidth + 'px'");
  gap: 4px;
  padding: 8px 12px;
  border: 1px solid var(--stroke-strong);
  border-radius: var(--radius-control);
  background: var(--surface-default);
}
.concept-node :deep(.vue-flow__handle) {
  opacity: 0;
}
:deep(.concept-focus .concept-node) {
  border-color: var(--brand-primary);
}
</style>
