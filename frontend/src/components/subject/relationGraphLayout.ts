import { onScopeDispose } from "vue";
import type { ElkNode } from "elkjs";
import ELK, { type ELK as ElkEngine } from "elkjs/lib/elk-api.js";
import workerUrl from "elkjs/lib/elk-worker.min.js?url";
import type { TableInfoVO } from "~/api/subject";
import type { GraphEdge } from "./useRelationGraph";

type LayoutNode = Pick<TableInfoVO, "id">;
/** A fact-to-dimension edge; an empty column attaches that end to the table header handle. */
type LayoutEdge = Pick<
  GraphEdge,
  "key" | "factTableId" | "dimensionTableId" | "factColumn" | "dimensionColumn"
>;

export const nodeWidth = 240;
const headerHeight = 32;
const rowHeight = 26;

function encoded(value: string) {
  return value.replace(/[^a-zA-Z0-9_]/g, (char) => `_x${char.charCodeAt(0).toString(16)}`);
}
export function portId(type: "source" | "target", tableId: string, column: string) {
  return `${type}-${tableId}-${encoded(column)}`;
}
/** Handle id on a table header: the port id of an empty column, which no real column produces. */
export function tablePortId(type: "source" | "target", tableId: string) {
  return portId(type, tableId, "");
}

/** Collapsed tables (`isExpanded` false) are laid out with the header height only. */
export function useRelationGraphLayout(
  columnsFor: (tableId: string) => string[],
  isExpanded: (tableId: string) => boolean = () => true,
) {
  const heightFor = (tableId: string) =>
    isExpanded(tableId)
      ? headerHeight + Math.max(1, columnsFor(tableId).length) * rowHeight + 2
      : headerHeight + 2;

  let elkInstance: ElkEngine | undefined;
  onScopeDispose(() => elkInstance?.terminateWorker());

  function highestDegreeTable(edges: LayoutEdge[]) {
    const degree = new Map<string, number>();
    for (const edge of edges) {
      degree.set(edge.factTableId, (degree.get(edge.factTableId) || 0) + 100);
      degree.set(edge.dimensionTableId, (degree.get(edge.dimensionTableId) || 0) + 1);
    }
    return [...degree.entries()].sort((a, b) => b[1] - a[1])[0]?.[0] || "";
  }
  function focusedRadialPositions(tables: LayoutNode[], edges: LayoutEdge[], focusId: string) {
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

  async function positionsFor(
    tables: LayoutNode[],
    edges: LayoutEdge[],
    focusedId: string,
    hasSearch: boolean,
  ) {
    const layoutTable = focusedId || (!hasSearch ? highestDegreeTable(edges) : "");
    if (layoutTable) {
      const radial = focusedRadialPositions(tables, edges, layoutTable);
      if (radial.size) return radial;
    }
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
        const ports = new Map<string, "EAST" | "WEST">();
        for (const edge of edges) {
          if (edge.factTableId === table.id)
            ports.set(portId("source", table.id, edge.factColumn), "EAST");
          if (edge.dimensionTableId === table.id)
            ports.set(portId("target", table.id, edge.dimensionColumn), "WEST");
        }
        return {
          id: table.id,
          width: nodeWidth,
          height: heightFor(table.id),
          ports: [...ports].map(([id, side]) => ({ id, properties: { side } })),
        };
      }),
      edges: edges.map((edge) => ({
        id: edge.key,
        sources: [portId("source", edge.factTableId, edge.factColumn)],
        targets: [portId("target", edge.dimensionTableId, edge.dimensionColumn)],
      })),
    };

    elkInstance ??= new ELK({ workerUrl, algorithms: ["force"] });
    const result = await elkInstance.layout(graph);
    return new Map((result.children ?? []).map(({ id, x, y }) => [id, { x: x ?? 0, y: y ?? 0 }]));
  }

  return { heightFor, positionsFor };
}
