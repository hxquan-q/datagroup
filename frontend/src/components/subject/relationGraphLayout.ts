import { Position } from "@xyflow/vue";
import type { TableInfoVO } from "~/api/subject";
import type { GraphEdge } from "./useRelationGraph";

type LayoutNode = Pick<TableInfoVO, "id">;
/** A fact-to-dimension edge; an empty column attaches that end to the table header handle. */
type LayoutEdge = Pick<
  GraphEdge,
  "key" | "factTableId" | "dimensionTableId" | "factColumn" | "dimensionColumn"
>;
type Point = { x: number; y: number };
type Box = { left: number; top: number; right: number; bottom: number };
type Segment = [Point, Point, Point, Point];
/** A straight vertical run of an edge through a row it skips, from (x, y1) down to (x, y2). */
export type RoutePass = { x: number; y1: number; y2: number };
export interface GraphLayout {
  /** Top-left corner of each table. */
  positions: Map<string, Point>;
  /** Passes of each edge that skips rows, by edge key. */
  routes: Map<string, RoutePass[]>;
  /** Curve parameter of each edge label on the edge's last segment; edges without room have none. */
  labelAt: Map<string, number>;
}

export const nodeWidth = 240;
const headerHeight = 32;
const rowHeight = 26;
const tablesPerRow = 3;
const nodeGap = 40;
/** Room for three tiers of 24px labels at t = 0.2, 0.5 and 0.8 of a vertical edge. */
const rowGap = 104;
const passWidth = 16;
const passNodeGap = 12;
const passGap = 4;
const isolatedGap = 64;
const focusColumnGap = 120;
const focusColumnHeight = 560;
const focusStackGap = 24;
const restGap = 72;
const labelHeight = 24;
const labelTries = [0.5, 0.35, 0.65, 0.2, 0.8];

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

/** xyflow's bezier control distance, so routed edges curve like its default edges. */
function controlOffset(distance: number) {
  return distance >= 0 ? 0.5 * distance : 0.25 * 25 * Math.sqrt(-distance);
}
function control(side: Position, from: Point, to: Point): Point {
  switch (side) {
    case Position.Left:
      return { x: from.x - controlOffset(from.x - to.x), y: from.y };
    case Position.Right:
      return { x: from.x + controlOffset(to.x - from.x), y: from.y };
    case Position.Top:
      return { x: from.x, y: from.y - controlOffset(from.y - to.y) };
    default:
      return { x: from.x, y: from.y + controlOffset(to.y - from.y) };
  }
}
function segments(
  source: Point,
  sourceSide: Position,
  target: Point,
  targetSide: Position,
  route: RoutePass[],
) {
  const result: Segment[] = [];
  let start = source;
  let side = sourceSide;
  for (const pass of route) {
    const entry = { x: pass.x, y: pass.y1 };
    result.push([start, control(side, start, entry), control(Position.Top, entry, start), entry]);
    start = { x: pass.x, y: pass.y2 };
    side = Position.Bottom;
  }
  result.push([start, control(side, start, target), control(targetSide, target, start), target]);
  return result;
}
function pointAt([p0, p1, p2, p3]: Segment, t: number): Point {
  const u = 1 - t;
  const [a, b, c, d] = [u * u * u, 3 * u * u * t, 3 * u * t * t, t * t * t];
  return {
    x: a * p0.x + b * p1.x + c * p2.x + d * p3.x,
    y: a * p0.y + b * p1.y + c * p2.y + d * p3.y,
  };
}

/**
 * A bezier edge that runs straight down through each pass, with its label at `labelT`
 * on the last segment.
 */
export function routedEdgePath(
  sourceX: number,
  sourceY: number,
  sourcePosition: Position,
  targetX: number,
  targetY: number,
  targetPosition: Position,
  route: RoutePass[] = [],
  labelT = 0.5,
) {
  const parts = segments(
    { x: sourceX, y: sourceY },
    sourcePosition,
    { x: targetX, y: targetY },
    targetPosition,
    route,
  );
  const path = parts
    .map(
      ([p0, p1, p2, p3], index) =>
        `${index ? "L" : "M"} ${p0.x},${p0.y} C ${p1.x},${p1.y} ${p2.x},${p2.y} ${p3.x},${p3.y}`,
    )
    .join(" ");
  const label = pointAt(parts[parts.length - 1], labelT);
  return { path, labelX: label.x, labelY: label.y };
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

  /**
   * Facts above their dimensions: longest-path layers ordered by barycenter, wrapped into
   * rows of at most three tables. A link that skips rows runs down a pass slot in each row
   * between, shared by the links leaving the same table. Tables without links follow in a grid.
   */
  function layered(tables: LayoutNode[], edges: LayoutEdge[], top: number, layout: GraphLayout) {
    const ids = new Set(tables.map(({ id }) => id));
    const links = new Map<string, { from: string; to: string; keys: string[] }>();
    const neighbors = new Map<string, Set<string>>();
    const predecessors = new Map<string, string[]>();
    const successors = new Map<string, string[]>();
    for (const { key, factTableId: from, dimensionTableId: to } of edges) {
      if (from === to || !ids.has(from) || !ids.has(to)) continue;
      const pair = links.get(`${from}|${to}`);
      if (pair) {
        pair.keys.push(key);
        continue;
      }
      links.set(`${from}|${to}`, { from, to, keys: [key] });
      for (const [id, other] of [
        [from, to],
        [to, from],
      ])
        neighbors.set(id, (neighbors.get(id) ?? new Set()).add(other));
      successors.set(from, [...(successors.get(from) ?? []), to]);
      predecessors.set(to, [...(predecessors.get(to) ?? []), from]);
    }
    const linked = tables.filter(({ id }) => neighbors.has(id)).map(({ id }) => id);
    const isolated = tables.filter(({ id }) => !neighbors.has(id)).map(({ id }) => id);

    // A cycle is broken at the table with the fewest unplaced predecessors.
    const layerOf = new Map<string, number>();
    const pending = new Map(linked.map((id) => [id, predecessors.get(id)?.length ?? 0]));
    while (layerOf.size < linked.length) {
      const open = linked.filter((id) => !layerOf.has(id));
      const next =
        open.find((id) => pending.get(id) === 0) ??
        open.reduce((best, id) => ((pending.get(id) ?? 0) < (pending.get(best) ?? 0) ? id : best));
      const placed = (predecessors.get(next) ?? []).filter((id) => layerOf.has(id));
      layerOf.set(next, Math.max(-1, ...placed.map((id) => layerOf.get(id) ?? 0)) + 1);
      for (const id of successors.get(next) ?? []) pending.set(id, (pending.get(id) ?? 0) - 1);
    }
    const layers: string[][] = [];
    for (const id of linked) (layers[layerOf.get(id) ?? 0] ??= []).push(id);

    const along = new Map<string, number>();
    const spread = (list: string[]) =>
      list.forEach((id, index) => along.set(id, (index + 0.5) / list.length));
    layers.forEach(spread);
    for (let sweep = 0; sweep < 4; sweep += 1) {
      const down = sweep % 2 === 0;
      for (let step = 0; step < layers.length; step += 1) {
        const layer = down ? step : layers.length - 1 - step;
        const center = new Map(
          layers[layer].map((id) => {
            const near = [...(neighbors.get(id) ?? [])].filter((other) =>
              down ? (layerOf.get(other) ?? 0) < layer : (layerOf.get(other) ?? 0) > layer,
            );
            const sum = near.reduce((total, other) => total + (along.get(other) ?? 0), 0);
            return [id, near.length ? sum / near.length : (along.get(id) ?? 0)];
          }),
        );
        layers[layer].sort((a, b) => (center.get(a) ?? 0) - (center.get(b) ?? 0));
        spread(layers[layer]);
      }
    }

    const rows: string[][] = [];
    for (const layer of layers) {
      const count = Math.ceil(layer.length / tablesPerRow);
      for (let row = 0, start = 0; row < count; row += 1) {
        const size = Math.ceil((layer.length - start) / (count - row));
        rows.push(layer.slice(start, start + size));
        start += size;
      }
    }
    const rowOf = new Map<string, number>();
    rows.forEach((row, index) => {
      row.forEach((id) => rowOf.set(id, index));
      spread(row);
    });

    const passes = rows.map(() => new Map<string, number[]>());
    for (const { from, to } of links.values()) {
      const [a, b] = [rowOf.get(from) ?? 0, rowOf.get(to) ?? 0];
      const [start, end] = [along.get(from) ?? 0, along.get(to) ?? 0];
      for (let row = a + 1; row < b; row += 1)
        passes[row].set(from, [
          ...(passes[row].get(from) ?? []),
          start + ((end - start) * (row - a)) / (b - a),
        ]);
    }

    const passX = rows.map(() => new Map<string, number>());
    const rowTop: number[] = [];
    const rowBottom: number[] = [];
    let y = top;
    rows.forEach((row, index) => {
      const items = [
        ...row.map((id) => ({ at: along.get(id) ?? 0, node: id, pass: "" })),
        ...[...passes[index]].map(([from, at]) => ({
          at: at.reduce((total, value) => total + value, 0) / at.length,
          node: "",
          pass: from,
        })),
      ].sort((a, b) => a.at - b.at);
      const gaps = items
        .slice(1)
        .map(({ node }, i) =>
          node && items[i].node ? nodeGap : node || items[i].node ? passNodeGap : passGap,
        );
      const width =
        items.reduce((total, { node }) => total + (node ? nodeWidth : passWidth), 0) +
        gaps.reduce((total, gap) => total + gap, 0);
      let x = -width / 2;
      items.forEach(({ node, pass }, i) => {
        if (i) x += gaps[i - 1];
        if (node) layout.positions.set(node, { x, y });
        else passX[index].set(pass, x + passWidth / 2);
        x += node ? nodeWidth : passWidth;
      });
      rowTop[index] = y;
      rowBottom[index] = y + Math.max(...row.map(heightFor));
      y = rowBottom[index] + rowGap;
    });
    for (const { from, to, keys } of links.values()) {
      const [a, b] = [rowOf.get(from) ?? 0, rowOf.get(to) ?? 0];
      if (b - a < 2) continue;
      const route: RoutePass[] = [];
      for (let row = a + 1; row < b; row += 1)
        route.push({ x: passX[row].get(from) ?? 0, y1: rowTop[row], y2: rowBottom[row] });
      keys.forEach((key) => layout.routes.set(key, route));
    }

    let gridTop = rows.length ? rowBottom[rows.length - 1] + isolatedGap : top;
    for (let start = 0; start < isolated.length; start += tablesPerRow) {
      const row = isolated.slice(start, start + tablesPerRow);
      const width = row.length * nodeWidth + (row.length - 1) * nodeGap;
      row.forEach((id, index) =>
        layout.positions.set(id, { x: -width / 2 + index * (nodeWidth + nodeGap), y: gridTop }),
      );
      gridTop += Math.max(...row.map(heightFor)) + focusStackGap;
    }
  }

  /**
   * The focused table at the center, the tables it references in columns on its right and
   * the tables referencing it on its left, ordered by the focused table's join rows. Other
   * tables are laid out below.
   */
  function focused(
    tables: LayoutNode[],
    edges: LayoutEdge[],
    focusId: string,
    layout: GraphLayout,
  ) {
    const focusRows = columnsFor(focusId);
    const firstRow = new Map<string, number>();
    const outgoing = new Set<string>();
    const incoming = new Set<string>();
    const note = (id: string, column: string, side: Set<string>) => {
      const row = focusRows.indexOf(column);
      side.add(id);
      firstRow.set(
        id,
        Math.min(firstRow.get(id) ?? focusRows.length, row < 0 ? focusRows.length : row),
      );
    };
    for (const edge of edges) {
      if (edge.factTableId === edge.dimensionTableId) continue;
      if (edge.factTableId === focusId) note(edge.dimensionTableId, edge.factColumn, outgoing);
      else if (edge.dimensionTableId === focusId)
        note(edge.factTableId, edge.dimensionColumn, incoming);
    }
    outgoing.forEach((id) => incoming.delete(id));
    const byRow = (side: Set<string>) =>
      [...side].sort((a, b) => (firstRow.get(a) ?? 0) - (firstRow.get(b) ?? 0));

    layout.positions.set(focusId, { x: -nodeWidth / 2, y: -heightFor(focusId) / 2 });
    const placeColumns = (list: string[], direction: 1 | -1) => {
      let column: string[] = [];
      let height = 0;
      let index = 0;
      const flush = () => {
        const offset = nodeWidth / 2 + focusColumnGap + index * (nodeWidth + focusColumnGap);
        const x = direction > 0 ? offset : -offset - nodeWidth;
        let y = -height / 2;
        for (const id of column) {
          layout.positions.set(id, { x, y });
          y += heightFor(id) + focusStackGap;
        }
        [column, height, index] = [[], 0, index + 1];
      };
      for (const id of list) {
        if (column.length && height + focusStackGap + heightFor(id) > focusColumnHeight) flush();
        height += (column.length ? focusStackGap : 0) + heightFor(id);
        column.push(id);
      }
      if (column.length) flush();
    };
    placeColumns(byRow(outgoing), 1);
    placeColumns(byRow(incoming), -1);

    const cluster = new Set([focusId, ...outgoing, ...incoming]);
    const bottom = Math.max(
      ...[...cluster].map((id) => (layout.positions.get(id)?.y ?? 0) + heightFor(id)),
    );
    layered(
      tables.filter(({ id }) => !cluster.has(id)),
      edges.filter((edge) => !cluster.has(edge.factTableId) && !cluster.has(edge.dimensionTableId)),
      bottom + restGap,
      layout,
    );
  }

  /** Puts each label between two collapsed tables at the first spot clear of tables and labels. */
  function placeLabels(
    edges: LayoutEdge[],
    layout: GraphLayout,
    labelWidth: (key: string) => number,
  ) {
    const taken: Box[] = [...layout.positions].map(([id, { x, y }]) => ({
      left: x,
      top: y,
      right: x + nodeWidth,
      bottom: y + heightFor(id),
    }));
    for (const edge of edges) {
      const source = layout.positions.get(edge.factTableId);
      const target = layout.positions.get(edge.dimensionTableId);
      if (!source || !target || isExpanded(edge.factTableId) || isExpanded(edge.dimensionTableId))
        continue;
      const parts = segments(
        { x: source.x + nodeWidth / 2, y: source.y + heightFor(edge.factTableId) },
        Position.Bottom,
        { x: target.x + nodeWidth / 2, y: target.y },
        Position.Top,
        layout.routes.get(edge.key) ?? [],
      );
      const width = labelWidth(edge.key);
      for (const t of labelTries) {
        const { x, y } = pointAt(parts[parts.length - 1], t);
        const box = {
          left: x - width / 2,
          top: y - labelHeight / 2,
          right: x + width / 2,
          bottom: y + labelHeight / 2,
        };
        const clear = taken.every(
          (other) =>
            box.right <= other.left ||
            box.left >= other.right ||
            box.bottom <= other.top ||
            box.top >= other.bottom,
        );
        if (!clear) continue;
        taken.push(box);
        layout.labelAt.set(edge.key, t);
        break;
      }
    }
  }

  function layoutFor(
    tables: LayoutNode[],
    edges: LayoutEdge[],
    focusedId: string,
    labelWidth?: (key: string) => number,
  ): GraphLayout {
    const layout: GraphLayout = { positions: new Map(), routes: new Map(), labelAt: new Map() };
    if (focusedId && tables.some(({ id }) => id === focusedId))
      focused(tables, edges, focusedId, layout);
    else layered(tables, edges, 0, layout);
    if (labelWidth) placeLabels(edges, layout, labelWidth);
    return layout;
  }

  return { heightFor, layoutFor };
}
