import { describe, expect, it } from "vitest";
import { getTabScrollLayout } from "../segmented-tab-scroll";

const tabs = [
  { left: 4, right: 74 },
  { left: 76, right: 164 },
  { left: 166, right: 240 },
  { left: 242, right: 314 },
  { left: 316, right: 410 },
];

describe("segmented tab scrolling", () => {
  it("reveals the active tab with a complete tab at the leading edge", () => {
    expect(getTabScrollLayout(tabs, 3, 250, 4, 0)).toEqual({ start: 72, endSpace: 74 });
  });

  it("pads the trailing edge so that the final tab can be revealed without clipping the leading tab", () => {
    expect(getTabScrollLayout(tabs, 4, 250, 4, 72)).toEqual({ start: 238, endSpace: 74 });
  });

  it("preserves an already visible active tab and aligned leading edge", () => {
    expect(getTabScrollLayout(tabs, 3, 250, 4, 72).start).toBe(72);
  });

  it("resets the scroller when everything fits", () => {
    expect(getTabScrollLayout(tabs, 4, 430, 4, 72)).toEqual({ start: 0, endSpace: 0 });
  });
});
