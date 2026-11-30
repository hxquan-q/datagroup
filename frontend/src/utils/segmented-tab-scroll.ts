interface TabBounds {
  left: number;
  right: number;
}

export function getTabScrollLayout(
  tabs: TabBounds[],
  activeIndex: number,
  width: number,
  inset: number,
  current: number,
) {
  const last = tabs.at(-1);
  if (!last || last.right + inset <= width) return { start: 0, endSpace: 0 };

  const starts = tabs.map(({ left }) => Math.max(0, left - inset));
  const maxScroll = last.right + inset - width;
  const endSpace = (starts.find((start) => start >= maxScroll) ?? maxScroll) - maxScroll;
  const active = tabs[activeIndex];
  if (!active) return { start: current, endSpace };

  const first = Math.min(starts[activeIndex], Math.max(current, active.right + inset - width));
  const start = starts.find((candidate) => candidate >= first - 0.5) ?? starts[activeIndex];
  return { start, endSpace };
}
