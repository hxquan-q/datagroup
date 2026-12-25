export type ReleaseCardKey = "preflight" | "changes" | "history" | "access";

export const RELEASE_CARD_ORDER: ReleaseCardKey[] = ["preflight", "changes", "history", "access"];
export const RELEASE_COLUMN_GAP = 16;
export const RELEASE_COLLAPSE = 900;
export const RELEASE_STRETCH_LIMIT = 128;

export type ReleaseCardHeights = Record<ReleaseCardKey, number>;

export interface ReleaseLayout {
  /** Left column top to bottom, then the right column top to bottom. */
  order: ReleaseCardKey[];
  /** Last card of the shorter column that takes the leftover space, or null. */
  stretchKey: ReleaseCardKey | null;
  stretchPx: number;
}

function columnHeight(keys: ReleaseCardKey[], heights: ReleaseCardHeights) {
  return keys.reduce((sum, key) => sum + heights[key], 0) + RELEASE_COLUMN_GAP * (keys.length - 1);
}

/* Tie-break, lower wins: preflight on the left (8), then changes on the left (4), then history
   on the right (2), then access on the right (1). */
function sideScore(left: ReleaseCardKey[]) {
  const has = (key: ReleaseCardKey) => left.includes(key);
  return (
    (has("preflight") ? 0 : 8) +
    (has("changes") ? 0 : 4) +
    (has("history") ? 2 : 0) +
    (has("access") ? 1 : 0)
  );
}

export function chooseReleaseLayout(
  heights: ReleaseCardHeights,
  singleColumn: boolean,
): ReleaseLayout {
  if (singleColumn) return { order: [...RELEASE_CARD_ORDER], stretchKey: null, stretchPx: 0 };
  let best: { left: ReleaseCardKey[]; right: ReleaseCardKey[]; diff: number } | undefined;
  const full = 1 << RELEASE_CARD_ORDER.length;
  for (let mask = 1; mask < full - 1; mask++) {
    const left = RELEASE_CARD_ORDER.filter((_, index) => mask & (1 << index));
    const right = RELEASE_CARD_ORDER.filter((_, index) => !(mask & (1 << index)));
    const diff = Math.abs(columnHeight(left, heights) - columnHeight(right, heights));
    if (
      !best ||
      diff < best.diff - 0.01 ||
      (Math.abs(diff - best.diff) <= 0.01 && sideScore(left) < sideScore(best.left))
    ) {
      best = { left, right, diff };
    }
  }
  if (!best) return { order: [...RELEASE_CARD_ORDER], stretchKey: null, stretchPx: 0 };
  const shorter =
    columnHeight(best.left, heights) <= columnHeight(best.right, heights) ? best.left : best.right;
  const stretchPx = best.diff <= RELEASE_STRETCH_LIMIT ? best.diff : 0;
  return {
    order: [...best.left, ...best.right],
    stretchKey: stretchPx > 0 ? shorter[shorter.length - 1] : null,
    stretchPx,
  };
}

/* Keeps an existing two-column order and refits its bottom stretch to the current heights.
   The order is split at the column break whose column heights are closest; ties prefer the
   break that fills more cards into the left column, matching the browser's column fill.
   A single-column board keeps the fixed card order without stretch. */
export function refitReleaseLayout(
  heights: ReleaseCardHeights,
  order: ReleaseCardKey[],
  singleColumn: boolean,
): ReleaseLayout {
  if (singleColumn) return { order: [...RELEASE_CARD_ORDER], stretchKey: null, stretchPx: 0 };
  let best: { left: ReleaseCardKey[]; right: ReleaseCardKey[]; diff: number } | undefined;
  for (let end = 1; end < order.length; end++) {
    const left = order.slice(0, end);
    const right = order.slice(end);
    const diff = Math.abs(columnHeight(left, heights) - columnHeight(right, heights));
    if (
      !best ||
      diff < best.diff - 0.01 ||
      (Math.abs(diff - best.diff) <= 0.01 && left.length > best.left.length)
    ) {
      best = { left, right, diff };
    }
  }
  if (!best) return { order: [...order], stretchKey: null, stretchPx: 0 };
  const shorter =
    columnHeight(best.left, heights) <= columnHeight(best.right, heights) ? best.left : best.right;
  const stretchPx = best.diff <= RELEASE_STRETCH_LIMIT ? best.diff : 0;
  return {
    order: [...best.left, ...best.right],
    stretchKey: stretchPx > 0 ? shorter[shorter.length - 1] : null,
    stretchPx,
  };
}
