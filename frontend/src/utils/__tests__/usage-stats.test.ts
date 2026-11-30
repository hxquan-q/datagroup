import { describe, expect, it } from "vitest";
import type { DailyStatItem, McpUsageStatsVO } from "~/api/mcp-usage";
import { fillDailyTrendGaps, toTrendSparkPoints } from "../usage-stats";

function row(date: string, successCalls: number): DailyStatItem {
  return {
    date,
    total_calls: successCalls,
    success_calls: successCalls,
    failed_calls: 0,
    success_rate: 100,
    avg_duration_ms: 12,
  };
}

describe("fillDailyTrendGaps", () => {
  it("fills idle days between active dates in chronological order", () => {
    const rows = fillDailyTrendGaps([row("2026-01-03", 3), row("2026-01-01", 1)]);

    expect(rows.map((item) => item.date)).toEqual(["2026-01-01", "2026-01-02", "2026-01-03"]);
    expect(rows[1]).toMatchObject({
      total_calls: 0,
      success_calls: 0,
      failed_calls: 0,
      success_rate: null,
    });
  });

  it("keeps a single active day unchanged", () => {
    expect(fillDailyTrendGaps([row("2026-01-01", 1)])).toHaveLength(1);
  });
});

function statsWithTrend(dailyTrend: DailyStatItem[]): McpUsageStatsVO {
  return {
    total_calls: 0,
    today_calls: 0,
    success_rate: 100,
    avg_duration_ms: 0,
    daily_trend: dailyTrend,
    tool_distribution: [],
  };
}

describe("toTrendSparkPoints", () => {
  it("returns an empty list when stats is missing", () => {
    expect(toTrendSparkPoints(null)).toEqual([]);
    expect(toTrendSparkPoints(undefined)).toEqual([]);
  });

  it("fills the full day window with zeros when there are no calls", () => {
    const points = toTrendSparkPoints(statsWithTrend([]), 3, "2026-01-03");

    expect(points).toEqual([
      { label: "2026-01-01", value: 0 },
      { label: "2026-01-02", value: 0 },
      { label: "2026-01-03", value: 0 },
    ]);
  });

  it("maps active days and fills idle days with zero across the window", () => {
    const points = toTrendSparkPoints(
      statsWithTrend([row("2026-01-01", 4), row("2026-01-03", 6)]),
      3,
      "2026-01-03",
    );

    expect(points).toEqual([
      { label: "2026-01-01", value: 4 },
      { label: "2026-01-02", value: 0 },
      { label: "2026-01-03", value: 6 },
    ]);
  });

  it("retains calls from an earlier server date when the browser date is ahead", () => {
    const points = toTrendSparkPoints(
      statsWithTrend([row("2026-01-01", 2), row("2026-01-03", 5)]),
      3,
      "2026-01-04",
    );

    expect(points).toEqual([
      { label: "2026-01-01", value: 2 },
      { label: "2026-01-02", value: 0 },
      { label: "2026-01-03", value: 5 },
      { label: "2026-01-04", value: 0 },
    ]);
  });
});
