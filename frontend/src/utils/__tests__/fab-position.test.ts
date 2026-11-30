import { describe, expect, it } from "vitest";
import { clampFabPos, defaultFabPos, DRAG_THRESHOLD, panelPlacement } from "../fab-position";

describe("fab position", () => {
  it("keeps a restored position inside a smaller viewport", () => {
    const clamped = clampFabPos({ x: 1900, y: 1000 }, { width: 800, height: 600 });
    expect(clamped.x).toBeLessThanOrEqual(800 - 8 - 26);
    expect(clamped.y).toBeLessThanOrEqual(600 - 8 - 26);
    expect(clamped.x).toBeGreaterThanOrEqual(8 + 26);
    expect(clamped.y).toBeGreaterThanOrEqual(8 + 26);
  });

  it("defaults to the bottom-right corner", () => {
    expect(defaultFabPos({ width: 1440, height: 900 })).toEqual({ x: 1390, y: 850 });
    expect(defaultFabPos({ width: 390, height: 844 })).toEqual({ x: 352, y: 806 });
  });

  it("places the panel below the launcher in the upper half", () => {
    const placement = panelPlacement({ x: 700, y: 100 }, { width: 1440, height: 900 });
    expect(placement.top).toBe(100 + 26 + 12);
    expect(placement.bottom).toBeUndefined();
    expect(placement.width).toBe(400);
  });

  it("places the panel above the launcher in the lower half", () => {
    const placement = panelPlacement({ x: 700, y: 800 }, { width: 1440, height: 900 });
    expect(placement.bottom).toBe(900 - 800 + 26 + 12);
    expect(placement.top).toBeUndefined();
  });

  it("caps the panel height to the space on the open side in short viewports", () => {
    const placement = panelPlacement({ x: 187, y: 190 }, { width: 375, height: 375 });
    const aboveSpace = 190 - 26 - 12 - 8;
    expect(placement.maxHeight).toBe(aboveSpace);
    expect(placement.maxHeight).toBeLessThan(200);
  });

  it("keeps the panel inside narrow viewports", () => {
    const placement = panelPlacement({ x: 10, y: 400 }, { width: 390, height: 844 });
    expect(placement.left).toBe(8);
    expect(placement.width).toBe(374);
  });

  it("treats movement below the threshold as a click", () => {
    expect(Math.hypot(2, 2)).toBeLessThan(DRAG_THRESHOLD);
    expect(Math.hypot(3, 3)).toBeGreaterThan(DRAG_THRESHOLD);
  });
});
