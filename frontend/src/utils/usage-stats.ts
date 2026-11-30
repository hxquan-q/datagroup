import type { DailyStatItem, McpUsageStatsVO } from "~/api/mcp-usage";

export interface DailyTrendRow extends Omit<DailyStatItem, "success_rate"> {
  success_rate: number | null;
}

const DAY_MS = 24 * 60 * 60 * 1000;

function toUtcDay(date: string): number {
  return Date.parse(`${date}T00:00:00Z`);
}

function formatLocalDate(date: Date): string {
  const year = date.getFullYear();
  const month = String(date.getMonth() + 1).padStart(2, "0");
  const day = String(date.getDate()).padStart(2, "0");
  return `${year}-${month}-${day}`;
}

export function fillDailyTrendGaps(items: DailyStatItem[]): DailyTrendRow[] {
  const sorted = [...items].sort((a, b) => a.date.localeCompare(b.date));
  if (sorted.length < 2) {
    return sorted;
  }

  const rowsByDate = new Map(sorted.map((item) => [item.date, item]));
  const start = toUtcDay(sorted[0].date);
  const end = toUtcDay(sorted[sorted.length - 1].date);
  const rows: DailyTrendRow[] = [];

  for (let timestamp = start; timestamp <= end; timestamp += DAY_MS) {
    const date = new Date(timestamp).toISOString().slice(0, 10);
    rows.push(
      rowsByDate.get(date) ?? {
        date,
        total_calls: 0,
        success_calls: 0,
        failed_calls: 0,
        success_rate: null,
        avg_duration_ms: 0,
      },
    );
  }

  return rows;
}

export interface TrendSparkPoint {
  label: string;
  value: number;
}

export function toTrendSparkPoints(
  stats: McpUsageStatsVO | null | undefined,
  days = 15,
  endDate?: string,
): TrendSparkPoint[] {
  if (!stats || days <= 0) {
    return [];
  }

  const callsByDate = new Map<string, number>();
  let latestDate = endDate ?? formatLocalDate(new Date());
  let earliestDate: string | null = null;
  for (const item of stats.daily_trend ?? []) {
    callsByDate.set(item.date, item.total_calls);
    if (item.date > latestDate) {
      latestDate = item.date;
    }
    if (!earliestDate || item.date < earliestDate) {
      earliestDate = item.date;
    }
  }

  const endTs = toUtcDay(latestDate);
  const windowStartTs = endTs - (days - 1) * DAY_MS;
  const startTs = earliestDate ? Math.min(windowStartTs, toUtcDay(earliestDate)) : windowStartTs;
  const points: TrendSparkPoint[] = [];

  for (let timestamp = startTs; timestamp <= endTs; timestamp += DAY_MS) {
    const date = new Date(timestamp).toISOString().slice(0, 10);
    points.push({
      label: date,
      value: callsByDate.get(date) ?? 0,
    });
  }

  return points;
}
