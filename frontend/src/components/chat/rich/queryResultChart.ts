import type { AssistantCell, AssistantMetricEvidence, AssistantResult } from "~/api/assistantChat";
import { cellText } from "~/components/assistant/queryResultTable";
import { compareTimes, parseTime, type ResultTime } from "~/components/assistant/queryResultTime";
import { exactNumberText } from "~/utils/decimal";

export interface QueryChartSeries {
  measure: string;
  values: (number | null)[];
}

export type QueryChart =
  | {
      type: "bar";
      dimension: string;
      categories: string[];
      series: QueryChartSeries[];
      sampled: boolean;
      transposed?: boolean;
    }
  | {
      type: "line";
      dimension: string;
      categories: string[];
      series: QueryChartSeries[];
      grouped?: { dimension: string; metric: string };
      sampled: boolean;
    }
  | {
      type: "pie";
      dimension: string;
      measure: string;
      labels: string[];
      values: number[];
      sampled: boolean;
    }
  | {
      type: "scatter";
      xMeasure: string;
      yMeasure: string;
      points: [number, number][];
      sampled: boolean;
    };

const MAX_CATEGORY_POINTS = 15;
const MAX_LINE_POINTS = 60;
const MAX_SCATTER_POINTS = 200;
const MAX_SERIES = 4;

type QuestionHint = "trend" | "ranking" | "comparison" | "correlation" | "proportion" | "none";

interface ColumnProfile {
  index: number;
  name: string;
  label: string;
  numeric: boolean;
  category: boolean;
  times?: ResultTime[];
}

export function recommendQueryChart(
  result: AssistantResult,
  question?: string,
  labels: string[] = result.columns,
): QueryChart | undefined {
  const { columns, rows } = result;
  if (!columns.length || !rows.length) return;
  const profiles = columns.map((name, index) => profileColumn(name, labels[index], index, rows));
  const findColumn = (name: string) =>
    profiles.find((profile) => profile.name.toLowerCase() === name.toLowerCase());
  const metric = findColumn("metric_value");
  const { time_grain: grain, dimensions = [] } = result.evidence ?? {};
  if (grain || (metric && dimensions.length)) {
    if (!metric?.numeric || rows.length < 2 || dimensions.length > 1) return;
    const group = dimensions.length ? findColumn(dimensions[0]) : undefined;
    if (dimensions.length && (!group || group === metric)) return;
    if (columns.length !== dimensions.length + (grain ? 2 : 1)) return;
    if (grain) {
      const bucket = findColumn("bucket_start");
      if (!bucket || bucket === group) return;
      if (!group && bucket.times && questionHint(question) === "ranking")
        return barChart(bucket, [metric], rows, question);
      return metricTrendChart(result, grain, bucket, metric, group);
    }
    if (group) return groupedMetricChart(rows, group, metric, question);
  }

  const numeric = profiles.filter((profile) => profile.numeric);
  const categorical = profiles.filter((profile) => profile.category);
  if (!numeric.length) return;

  if (rows.length === 1) {
    return numeric.length > 1 ? metricComparison(labels, rows[0], numeric) : undefined;
  }

  const hint = questionHint(question);
  if (hint === "correlation" && numeric.length >= 2) {
    return scatterChart(numeric[0], numeric[1], rows);
  }

  if (categorical.length > 1) return;
  const dimension = categorical[0];
  if (!dimension) {
    if (numeric.length >= 2) return scatterChart(numeric[0], numeric[1], rows);
    return;
  }

  const candidates =
    hint === "ranking" || hint === "proportion"
      ? requestedMeasures(profiles, dimension, numeric, hint, question)
      : numeric;
  const measures = candidates.slice(0, MAX_SERIES);
  if (!measures.length) return;

  if (hint === "proportion" && rows.length <= 10 && !result.truncated) {
    const pieMeasure = choosePieMeasure(candidates);
    const pie = pieMeasure ? pieChart(dimension, pieMeasure, rows) : undefined;
    if (pie) return pie;
  }

  if (hint === "trend" || (dimension.times && hint !== "ranking")) {
    return lineChart(dimension, measures, rows);
  }

  return barChart(dimension, measures, rows, question);
}

/** A dimension identifies a group even when its values are numbers. */
function groupedMetricChart(
  rows: AssistantCell[][],
  group: ColumnProfile,
  metric: ColumnProfile,
  question?: string,
): QueryChart | undefined {
  const names = rows.map((row) => cellText(row, group.index).trim());
  if (names.some((name) => !name) || new Set(names).size !== rows.length) return;
  const year = /(?:year|(?:^|_)yr|年度?|年份)$/i.test(group.name);
  if (
    group.category &&
    group.times &&
    (year || names.every((name) => !/^\d{4}$/.test(name))) &&
    questionHint(question) !== "ranking"
  )
    return lineChart(group, [metric], rows);
  return barChart(group, [metric], rows, question);
}

type TimeGrain = NonNullable<AssistantMetricEvidence["time_grain"]>;

/** The backend returns calendar dates in the metric's time zone. UTC arithmetic keeps them independent of the browser's time zone. */
function calendarAxis(dates: string[], grain: TimeGrain): string[] | undefined {
  const cursor = new Date(dates[0] + "T00:00:00Z");
  const categories: string[] = [];
  for (const date of dates) {
    let next: string;
    do {
      next = cursor.toISOString().slice(0, 10);
      if (next > date || categories.length === MAX_LINE_POINTS) return;
      categories.push(next);
      if (grain === "month") cursor.setUTCMonth(cursor.getUTCMonth() + 1);
      else cursor.setUTCDate(cursor.getUTCDate() + (grain === "week" ? 7 : 1));
    } while (next < date);
  }
  return categories;
}

function metricTrendChart(
  { rows, truncated }: AssistantResult,
  grain: TimeGrain,
  bucket: ColumnProfile,
  metric: ColumnProfile,
  group?: ColumnProfile,
): QueryChart | undefined {
  if (group && truncated) return;
  const periods = new Set<string>();
  const groups = new Map<string, { key: AssistantCell; values: Map<string, number> }>();
  for (const row of rows) {
    const period = cellText(row, bucket.index).trim();
    const name = group ? cellText(row, group.index).trim() : metric.label;
    const key = group ? row[group.index] : metric.label;
    if (!name || !/^\d{4}-\d\d-\d\d$/.test(period) || !parseTime(period)) return;
    periods.add(period);
    const series = groups.get(name) ?? { key, values: new Map<string, number>() };
    if (series.key !== key || series.values.has(period)) return;
    series.values.set(period, row[metric.index] as number);
    groups.set(name, series);
    if (groups.size > MAX_SERIES || (group && periods.size > MAX_LINE_POINTS)) return;
  }
  if (periods.size < 2) return;
  const observed = [...periods].sort().slice(0, MAX_LINE_POINTS);
  const categories = calendarAxis(observed, grain);
  if (!categories || (truncated && categories.length > observed.length)) return;
  return {
    type: "line",
    dimension: bucket.label,
    grouped: group ? { dimension: group.label, metric: metric.label } : undefined,
    categories,
    series: [...groups].map(([measure, { values }]) => ({
      measure,
      values: categories.map((period) => values.get(period) ?? null),
    })),
    sampled: periods.size > MAX_LINE_POINTS,
  };
}

function metricComparison(
  columns: string[],
  row: AssistantCell[],
  numeric: ColumnProfile[],
): QueryChart {
  const selected = numeric.slice(0, MAX_CATEGORY_POINTS);
  return {
    type: "bar",
    dimension: "metric",
    transposed: true,
    categories: selected.map((profile) => columns[profile.index]),
    series: [
      {
        measure: "value",
        values: selected.map((profile) => row[profile.index] as number),
      },
    ],
    sampled: numeric.length > selected.length,
  };
}

function barChart(
  dimension: ColumnProfile,
  measures: ColumnProfile[],
  rows: AssistantCell[][],
  question?: string,
): QueryChart {
  const lowestFirst = /最低|最少|最小|垫底|倒数|lowest|smallest|bottom/i.test(question ?? "");
  const ordered = [...rows].sort((a, b) => {
    const difference = (a[measures[0].index] as number) - (b[measures[0].index] as number);
    return lowestFirst ? difference : -difference;
  });
  const selected = ordered.slice(0, MAX_CATEGORY_POINTS);
  return {
    type: "bar",
    dimension: dimension.label,
    categories: selected.map((row) => cellText(row, dimension.index).trim()),
    series: measures.map((measure) => ({
      measure: measure.label,
      values: selected.map((row) => row[measure.index] as number),
    })),
    sampled: rows.length > selected.length,
  };
}

function lineChart(
  dimension: ColumnProfile,
  measures: ColumnProfile[],
  rows: AssistantCell[][],
): QueryChart {
  const ordered = dimension.times
    ? dimension.times
        .map((time, index) => ({ time, row: rows[index] }))
        .sort((a, b) => compareTimes(a.time, b.time))
        .map(({ row }) => row)
    : rows;
  const selected = ordered.slice(0, MAX_LINE_POINTS);
  return {
    type: "line",
    dimension: dimension.label,
    categories: selected.map((row) => String(row[dimension.index]).trim()),
    series: measures.map((measure) => ({
      measure: measure.label,
      values: selected.map((row) => row[measure.index] as number),
    })),
    sampled: rows.length > selected.length,
  };
}

function pieChart(
  dimension: ColumnProfile,
  measure: ColumnProfile,
  rows: AssistantCell[][],
): QueryChart | undefined {
  const values = rows.map((row) => row[measure.index] as number);
  if (values.some((value) => value < 0) || !values.some((value) => value > 0)) return;
  const selected = [...rows]
    .sort((a, b) => (b[measure.index] as number) - (a[measure.index] as number))
    .slice(0, 10);
  return {
    type: "pie",
    dimension: dimension.label,
    measure: measure.label,
    labels: selected.map((row) => String(row[dimension.index]).trim()),
    values: selected.map((row) => row[measure.index] as number),
    sampled: rows.length > selected.length,
  };
}

function scatterChart(x: ColumnProfile, y: ColumnProfile, rows: AssistantCell[][]): QueryChart {
  const selected = rows.slice(0, MAX_SCATTER_POINTS);
  return {
    type: "scatter",
    xMeasure: x.label,
    yMeasure: y.label,
    points: selected.map((row) => [row[x.index] as number, row[y.index] as number]),
    sampled: rows.length > selected.length,
  };
}

/** A named measure takes precedence over the column order, including when it cannot be plotted. */
function requestedMeasures(
  profiles: ColumnProfile[],
  dimension: ColumnProfile,
  numeric: ColumnProfile[],
  hint: "ranking" | "proportion",
  question = "",
) {
  let text = question.toLowerCase();
  const words = new Set(text.match(/[a-z0-9_]+/g));
  const named: ColumnProfile[] = [];
  // Consume longer names first so a shorter name can still be mentioned separately.
  const candidates = profiles
    .filter((profile) => profile !== dimension && !identifierLike(profile.name))
    .sort((a, b) => b.name.length - a.name.length);
  const orderBy =
    hint === "ranking"
      ? text
          .split(/按|\bby\b/)
          .slice(1)
          .at(-1)
          ?.trimStart()
      : undefined;
  for (const profile of candidates) {
    const name = profile.name.trim().toLowerCase();
    if (!name || (/^[a-z0-9_]+$/.test(name) && !words.has(name))) continue;
    const start = text.indexOf(name);
    if (start < 0) continue;
    if (!profile.numeric || (start > 0 && /[不未非无]/.test(text[start - 1]))) return [];
    if (orderBy?.startsWith(name)) return [profile];
    named.push(profile);
    text = text.replaceAll(name, " ");
  }
  if (hint === "ranking" && named.length > 1) return [];
  return named.length ? named : numeric;
}

function choosePieMeasure(measures: ColumnProfile[]) {
  const candidates = measures.filter(
    ({ name }) =>
      !/(?:^metric_value$|pct|percent|ratio|rate|yield|share|占比|比例|百分比|份额|率|[%％])/i.test(
        name,
      ),
  );
  return candidates.length === 1 ? candidates[0] : undefined;
}

function profileColumn(
  name: string,
  label: string,
  index: number,
  rows: AssistantCell[][],
): ColumnProfile {
  const values = rows.map((row) => row[index]);
  const numeric =
    !identifierLike(name) &&
    values.every(
      (value, i) =>
        typeof value === "number" && Number.isFinite(value) && !exactNumberText(rows[i], index),
    );
  const strings = values.every(
    (value): value is string => typeof value === "string" && Boolean(value.trim()),
  );
  const unique =
    strings && new Set(values.map((value) => (value as string).trim())).size === rows.length;
  const times = unique
    ? values.map((value) => {
        const text = value.trim();
        return parseTime(/^\d{4}$/.test(text) ? text + "-01" : text);
      })
    : undefined;
  return {
    index,
    name,
    label,
    numeric,
    category: !identifierLike(name) && strings && unique,
    times: times?.every((time) => time !== undefined) ? times : undefined,
  };
}

function identifierLike(name: string) {
  return (
    /(?:^|[_\s])(?:id|code)$|编号|序号|编码/i.test(name.trim()) ||
    /(?:Id|ID|Code)$/.test(name.trim())
  );
}

function questionHint(question?: string): QuestionHint {
  if (!question) return "none";
  if (/排行|排名|\brank(?:ed|ing)?\b/i.test(question)) return "ranking";
  if (
    /趋势|走势|变化|增长|逐[月日周年季]|按[月日周年季]|同比|环比|trend|over time|monthly|daily|yearly/i.test(
      question,
    )
  ) {
    return "trend";
  }
  if (/相关|关系|关联|散点|correlation|relationship|versus|\bvs\b/i.test(question))
    return "correlation";
  if (/占比|比例|构成|份额|share|proportion|percentage of/i.test(question)) return "proportion";
  if (/top\s*\d*|前\s*\d+|最(?:多|少|高|低|大|小)|highest|lowest|smallest|bottom/i.test(question)) {
    return "ranking";
  }
  if (/对比|比较|差异|compare|comparison|difference/i.test(question)) return "comparison";
  return "none";
}
