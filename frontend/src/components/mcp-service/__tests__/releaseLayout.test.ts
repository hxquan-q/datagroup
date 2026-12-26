import { describe, expect, it } from "vitest";
import {
  RELEASE_CARD_ORDER,
  chooseReleaseLayout,
  refitReleaseLayout,
  type ReleaseCardHeights,
  type ReleaseCardKey,
} from "../releaseLayout";

const heights = (preflight: number, changes: number, history: number, access: number) =>
  ({ preflight, changes, history, access }) as ReleaseCardHeights;

describe("release card column layout", () => {
  it("keeps the fixed card order without stretching in a single column", () => {
    const layout = chooseReleaseLayout(heights(460.81, 588.44, 307.94, 185.94), true);
    expect(layout).toEqual({
      order: RELEASE_CARD_ORDER,
      stretchKey: null,
      stretchPx: 0,
    });
  });

  it("puts preflight and history left, changes and access right for the current data", () => {
    const layout = chooseReleaseLayout(heights(460.81, 588.44, 307.94, 185.94), false);
    expect(layout.order).toEqual(["preflight", "history", "changes", "access"]);
    expect(layout.stretchKey).toBe("history");
    expect(layout.stretchPx).toBeCloseTo(5.63, 2);
  });

  it("puts the long history column on the right when there are many versions", () => {
    const layout = chooseReleaseLayout(heights(460.81, 280.44, 951.94, 185.94), false);
    expect(layout.order).toEqual(["preflight", "changes", "access", "history"]);
    expect(layout.stretchKey).toBe("history");
    expect(layout.stretchPx).toBeCloseTo(7.25, 2);
  });

  it("stretches access below the short history card when there are many changes", () => {
    const layout = chooseReleaseLayout(heights(460.81, 852.44, 153.94, 185.94), false);
    expect(layout.order).toEqual(["preflight", "history", "access", "changes"]);
    expect(layout.stretchKey).toBe("access");
    expect(layout.stretchPx).toBeCloseTo(19.75, 2);
  });

  it("leaves the columns at natural height when the best split differs by more than 128px", () => {
    const layout = chooseReleaseLayout(heights(460.81, 280.44, 2376.94, 185.94), false);
    expect(layout.order).toEqual(["preflight", "changes", "access", "history"]);
    expect(layout.stretchKey).toBeNull();
    expect(layout.stretchPx).toBe(0);
  });

  it("allows exactly 128px of stretch and rejects anything larger", () => {
    const atLimit = chooseReleaseLayout(heights(560, 200, 100, 100), false);
    expect(atLimit.stretchPx).toBeCloseTo(128, 2);
    expect(atLimit.stretchKey).toBe("access");

    const pastLimit = chooseReleaseLayout(heights(560.01, 200, 100, 100), false);
    expect(pastLimit.stretchPx).toBe(0);
    expect(pastLimit.stretchKey).toBeNull();
  });

  it("breaks ties by keeping preflight and changes left, then history and access right", () => {
    expect(chooseReleaseLayout(heights(100, 100, 100, 100), false)).toEqual({
      order: ["preflight", "changes", "history", "access"],
      stretchKey: null,
      stretchPx: 0,
    });
    // Preflight+history and preflight+access tie on height; access stays left over history.
    expect(chooseReleaseLayout(heights(400, 300, 100, 100), false).order).toEqual([
      "preflight",
      "access",
      "changes",
      "history",
    ]);
  });

  it("keeps the current order and recomputes the stretch from the measured heights", () => {
    const order: ReleaseCardKey[] = ["preflight", "history", "changes", "access"];
    const settled = refitReleaseLayout(heights(460.81, 588.44, 307.94, 185.94), order, false);
    expect(settled.order).toEqual(order);
    expect(settled.stretchKey).toBe("history");
    expect(settled.stretchPx).toBeCloseTo(5.63, 2);

    const checking = refitReleaseLayout(heights(433.81, 588.44, 307.94, 185.94), order, false);
    expect(checking.order).toEqual(order);
    expect(checking.stretchKey).toBe("history");
    expect(checking.stretchPx).toBeCloseTo(32.63, 2);
  });

  it("keeps the current order without stretch when its best split exceeds 128px", () => {
    const order: ReleaseCardKey[] = ["preflight", "changes", "access", "history"];
    const layout = refitReleaseLayout(heights(460.81, 280.44, 2376.94, 185.94), order, false);
    expect(layout.order).toEqual(order);
    expect(layout.stretchKey).toBeNull();
    expect(layout.stretchPx).toBe(0);
  });

  it("counts the 16px column gap when refitting a three-to-one split", () => {
    const order: ReleaseCardKey[] = ["preflight", "changes", "access", "history"];
    const settled = refitReleaseLayout(heights(460.81, 280.44, 951.94, 185.94), order, false);
    expect(settled.order).toEqual(order);
    expect(settled.stretchKey).toBe("history");
    expect(settled.stretchPx).toBeCloseTo(7.25, 2);

    const checking = refitReleaseLayout(heights(433.81, 280.44, 951.94, 185.94), order, false);
    expect(checking.order).toEqual(order);
    expect(checking.stretchKey).toBe("access");
    expect(checking.stretchPx).toBeCloseTo(19.75, 2);
  });

  it("stretches exactly 128px in a refit and drops the stretch past it", () => {
    const order: ReleaseCardKey[] = ["preflight", "changes", "history", "access"];
    const atLimit = refitReleaseLayout(heights(360, 200, 232, 200), order, false);
    expect(atLimit.order).toEqual(order);
    expect(atLimit.stretchKey).toBe("access");
    expect(atLimit.stretchPx).toBeCloseTo(128, 2);

    const pastLimit = refitReleaseLayout(heights(360.01, 200, 232, 200), order, false);
    expect(pastLimit.order).toEqual(order);
    expect(pastLimit.stretchKey).toBeNull();
    expect(pastLimit.stretchPx).toBe(0);
  });

  it("uses the fixed order without stretch for a single column", () => {
    const layout = refitReleaseLayout(
      heights(460.81, 588.44, 307.94, 185.94),
      ["preflight", "history", "changes", "access"],
      true,
    );
    expect(layout).toEqual({
      order: RELEASE_CARD_ORDER,
      stretchKey: null,
      stretchPx: 0,
    });
  });
});
