export interface Viewport {
  width: number;
  height: number;
}

export interface Point {
  x: number;
  y: number;
}

export const FAB_MARGIN = 8;
export const FAB_HALF = 26;
export const FAB_GAP = 12;
export const DRAG_THRESHOLD = 4;

export function defaultFabPos(viewport: Viewport): Point {
  const inset = viewport.width < 768 ? 12 : 24;
  return {
    x: viewport.width - inset - FAB_HALF,
    y: viewport.height - inset - FAB_HALF,
  };
}

export function isValidPoint(value: unknown): value is Point {
  if (!value || typeof value !== "object") return false;
  const { x, y } = value as { x?: unknown; y?: unknown };
  return typeof x === "number" && Number.isFinite(x) && typeof y === "number" && Number.isFinite(y);
}

export function parseFabPos(raw: string): Point | null {
  try {
    const parsed: unknown = JSON.parse(raw);
    return isValidPoint(parsed) ? { x: parsed.x, y: parsed.y } : null;
  } catch {
    return null;
  }
}

export function clampFabPos(pos: Point, viewport: Viewport): Point {
  const safe = isValidPoint(pos) ? pos : defaultFabPos(viewport);
  return {
    x: Math.min(Math.max(safe.x, FAB_MARGIN + FAB_HALF), viewport.width - FAB_MARGIN - FAB_HALF),
    y: Math.min(Math.max(safe.y, FAB_MARGIN + FAB_HALF), viewport.height - FAB_MARGIN - FAB_HALF),
  };
}

export interface PanelPlacement {
  left: number;
  top?: number;
  bottom?: number;
  width: number;
  maxHeight: number;
}

/** Places the chat panel above or below the launcher, sized to the space on that side. */
export function panelPlacement(pos: Point, viewport: Viewport): PanelPlacement {
  const width = Math.min(400, viewport.width - 16);
  const left = Math.max(8, Math.min(pos.x - width / 2, viewport.width - width - 8));
  const aboveSpace = pos.y - FAB_HALF - FAB_GAP - 8;
  const belowSpace = viewport.height - pos.y - FAB_HALF - FAB_GAP - 8;
  if (pos.y > viewport.height / 2) {
    return {
      left,
      bottom: viewport.height - pos.y + FAB_HALF + FAB_GAP,
      width,
      maxHeight: Math.min(600, Math.max(80, aboveSpace)),
    };
  }
  return {
    left,
    top: pos.y + FAB_HALF + FAB_GAP,
    width,
    maxHeight: Math.min(600, Math.max(80, belowSpace)),
  };
}
