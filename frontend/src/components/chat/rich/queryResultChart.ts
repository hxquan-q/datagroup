import type { AssistantCell, AssistantResult } from "~/api/assistantChat";

export interface QueryChartSeries {
  measure: string;
  values: number[];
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
  numeric: boolean;
  category: boolean;
  date: boolean;
}

export function recommendQueryChart(
  result: AssistantResult,
  question?: string,
): QueryChart | undefined {
  const { columns, rows } = result;
  if (!columns.length || !rows.length) return;

  const profiles = columns.map((name, index) => profileColumn(name, index, rows));
  const numeric = profiles.filter((profile) => profile.numeric);
  const categorical = profiles.filter((profile) => profile.category);
  const temporal = categorical.find((profile) => profile.date);
  if (!numeric.length) return;

  const hint = questionHint(question);
  if (rows.length === 1 && numeric.length > 1) {
    return metricComparison(columns, rows[0], numeric);
  }

  if (hint === "correlation" && numeric.length >= 2) {
    return scatterChart(numeric[0], numeric[1], rows);
  }

  if (categorical.length > 1) return;
  const dimension = temporal ?? categorical[0];
  if (!dimension) {
    if (numeric.length >= 2) return scatterChart(numeric[0], numeric[1], rows);
    return;
  }

  const measures = numeric
    .filter((profile) => profile.index !== dimension.index)
    .slice(0, MAX_SERIES);
  if (!measures.length) return;

  if (hint === "proportion" && rows.length <= 10 && !result.truncated) {
    const pieMeasure = choosePieMeasure(measures);
    const pie = pieMeasure ? pieChart(dimension, pieMeasure, rows) : undefined;
    if (pie) return pie;
  }

  if (hint === "trend" || temporal) {
    return lineChart(dimension, measures, rows, Boolean(temporal));
  }

  if (rows.length >= 2) {
    return barChart(dimension, measures, rows, question);
  }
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
  const lowestFirst = /最低|最少|垫底|倒数|lowest|smallest|bottom/i.test(question ?? "");
  const ordered = [...rows].sort((a, b) => {
    const difference = (a[measures[0].index] as number) - (b[measures[0].index] as number);
    return lowestFirst ? difference : -difference;
  });
  const selected = ordered.slice(0, MAX_CATEGORY_POINTS);
  return {
    type: "bar",
    dimension: dimension.name,
    categories: selected.map((row) => String(row[dimension.index]).trim()),
    series: measures.map((measure) => ({
      measure: measure.name,
      values: selected.map((row) => row[measure.index] as number),
    })),
    sampled: rows.length > selected.length,
  };
}

function lineChart(
  dimension: ColumnProfile,
  measures: ColumnProfile[],
  rows: AssistantCell[][],
  sortByDimension: boolean,
): QueryChart {
  const ordered = sortByDimension
    ? [...rows].sort((a, b) =>
        temporalSortKey(String(a[dimension.index])).localeCompare(
          temporalSortKey(String(b[dimension.index])),
        ),
      )
    : rows;
  const selected = ordered.slice(0, MAX_LINE_POINTS);
  return {
    type: "line",
    dimension: dimension.name,
    categories: selected.map((row) => String(row[dimension.index]).trim()),
    series: measures.map((measure) => ({
      measure: measure.name,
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
  if (rows.some((row) => (row[measure.index] as number) < 0)) return;
  const selected = [...rows]
    .sort((a, b) => (b[measure.index] as number) - (a[measure.index] as number))
    .slice(0, 10);
  return {
    type: "pie",
    dimension: dimension.name,
    measure: measure.name,
    labels: selected.map((row) => String(row[dimension.index]).trim()),
    values: selected.map((row) => row[measure.index] as number),
    sampled: rows.length > selected.length,
  };
}

function scatterChart(x: ColumnProfile, y: ColumnProfile, rows: AssistantCell[][]): QueryChart {
  const selected = rows.slice(0, MAX_SCATTER_POINTS);
  return {
    type: "scatter",
    xMeasure: x.name,
    yMeasure: y.name,
    points: selected.map((row) => [row[x.index] as number, row[y.index] as number]),
    sampled: rows.length > selected.length,
  };
}

function choosePieMeasure(measures: ColumnProfile[]) {
  return measures.find(
    (measure) =>
      !/(?:^metric_value$|pct|percent|ratio|rate|占比|比例|百分比|%)/i.test(measure.name),
  );
}

function profileColumn(name: string, index: number, rows: AssistantCell[][]): ColumnProfile {
  const values = rows.map((row) => row[index]);
  const numeric =
    !identifierLike(name) &&
    values.every((value) => typeof value === "number" && Number.isFinite(value));
  const strings = values.every(
    (value): value is string => typeof value === "string" && Boolean(value.trim()),
  );
  const unique =
    strings && new Set(values.map((value) => (value as string).trim())).size === rows.length;
  return {
    index,
    name,
    numeric,
    category: !identifierLike(name) && strings && unique,
    date: strings && unique && values.every((value) => dateLike(value as string)),
  };
}

function identifierLike(name: string) {
  return (
    /(?:^|[_\s])(?:id|code)$|编号|序号|编码/i.test(name.trim()) ||
    /(?:Id|ID|Code)$/.test(name.trim())
  );
}

function temporalSortKey(value: string) {
  const [datePart, timePart = ""] = value.trim().split(/[ T]/);
  const date = datePart
    .split(/[-/]/)
    .map((part, index) => (index === 0 ? part.padStart(4, "0") : part.padStart(2, "0")))
    .join("-");
  const time = timePart
    ? timePart
        .split(":")
        .map((part) => part.padStart(2, "0"))
        .join(":")
    : "";
  return `${date} ${time}`;
}

function dateLike(value: string) {
  return (
    /^\d{4}[-/]\d{1,2}[-/]\d{1,2}(?:[ T]\d{1,2}:\d{2}(?::\d{2})?)?$/.test(value.trim()) ||
    /^\d{4}[-/]\d{1,2}$/.test(value.trim()) ||
    /^\d{4}$/.test(value.trim())
  );
}

function questionHint(question?: string): QuestionHint {
  if (!question) return "none";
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
  if (
    /排行|排名|top\s*\d*|前\s*\d+|最(?:多|少|高|低|大|小)|ranking|rank|highest|lowest/i.test(
      question,
    )
  ) {
    return "ranking";
  }
  if (/对比|比较|差异|compare|comparison|difference/i.test(question)) return "comparison";
  return "none";
}
