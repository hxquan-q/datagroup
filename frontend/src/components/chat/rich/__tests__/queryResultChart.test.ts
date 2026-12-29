import { describe, expect, it } from "vitest";
import type { AssistantResult } from "~/api/assistantChat";
import { recommendQueryChart } from "../queryResultChart";

const result = (columns: string[], rows: AssistantResult["rows"]): AssistantResult => ({
  columns,
  rows,
  truncated: false,
  row_filtered: false,
  kind: "metric",
  sql_evidence: null,
});

describe("query result chart recommendation", () => {
  it("uses a line chart for a temporal trend and orders the axis", () => {
    expect(
      recommendQueryChart(
        result(
          ["day", "output", "target"],
          [
            ["2026-01-03", 30, 32],
            ["2026-01-01", 10, 12],
            ["2026-01-02", 20, 22],
          ],
        ),
        "查看产量趋势",
      ),
    ).toEqual({
      type: "line",
      dimension: "day",
      categories: ["2026-01-01", "2026-01-02", "2026-01-03"],
      series: [
        { measure: "output", values: [10, 20, 30] },
        { measure: "target", values: [12, 22, 32] },
      ],
      sampled: false,
    });
  });

  it("uses a pie chart only when the question asks for composition", () => {
    expect(
      recommendQueryChart(
        result(
          ["plant", "output"],
          [
            ["Taichung", 30],
            ["Taipei", 70],
          ],
        ),
        "各厂区产量占比",
      ),
    ).toEqual({
      type: "pie",
      dimension: "plant",
      measure: "output",
      labels: ["Taipei", "Taichung"],
      values: [70, 30],
      sampled: false,
    });

    expect(
      recommendQueryChart(
        result(
          ["plant", "output"],
          [
            ["Taichung", 30],
            ["Taipei", 70],
          ],
        ),
      )?.type,
    ).toBe("bar");
  });

  it("falls back to a bar chart when composition values cannot form a pie", () => {
    expect(
      recommendQueryChart(
        result(
          ["plant", "balance"],
          [
            ["A", -1],
            ["B", 2],
          ],
        ),
        "占比",
      )?.type,
    ).toBe("bar");
  });

  it("uses a scatter chart when the question asks about measure correlation", () => {
    expect(
      recommendQueryChart(
        result(
          ["temperature", "defects"],
          [
            [31, 5],
            [22, 2],
          ],
        ),
        "温度和缺陷数的相关性",
      ),
    ).toEqual({
      type: "scatter",
      xMeasure: "temperature",
      yMeasure: "defects",
      points: [
        [31, 5],
        [22, 2],
      ],
      sampled: false,
    });
  });

  it("transposes a single row of KPI measures into a comparison chart", () => {
    expect(recommendQueryChart(result(["total", "passed", "failed"], [[100, 96, 4]]))).toEqual({
      type: "bar",
      dimension: "metric",
      transposed: true,
      categories: ["total", "passed", "failed"],
      series: [{ measure: "value", values: [100, 96, 4] }],
      sampled: false,
    });
  });

  it("ranks categorical comparisons and caps dense axes", () => {
    const rows: AssistantResult["rows"] = Array.from({ length: 18 }, (_, index) => [
      `Line ${index + 1}`,
      index,
    ]);
    const chart = recommendQueryChart(result(["line", "output"], rows), "产量排名");
    expect(chart?.type).toBe("bar");
    if (chart?.type !== "bar") throw new Error("expected bar chart");
    expect(chart.categories).toHaveLength(15);
    expect(chart.categories[0]).toBe("Line 18");
    expect(chart.series[0].values[0]).toBe(17);
    expect(chart.sampled).toBe(true);
  });

  it("sorts unpadded year-month periods chronologically", () => {
    const chart = recommendQueryChart(
      result(
        ["month", "output"],
        [
          ["2026-10", 30],
          ["2026-2", 20],
        ],
      ),
      "产量趋势",
    );
    expect(chart?.type).toBe("line");
    if (chart?.type !== "line") throw new Error("expected line chart");
    expect(chart.categories).toEqual(["2026-2", "2026-10"]);
  });

  it("keeps the lowest values for a lowest-first ranking", () => {
    const rows: AssistantResult["rows"] = Array.from({ length: 18 }, (_, index) => [
      `Line ${18 - index}`,
      17 - index,
    ]);
    const chart = recommendQueryChart(result(["line", "output"], rows), "产量最低的产线排名");
    expect(chart?.type).toBe("bar");
    if (chart?.type !== "bar") throw new Error("expected bar chart");
    expect(chart.categories[0]).toBe("Line 1");
    expect(chart.series[0].values[0]).toBe(0);
  });

  it("does not treat incomplete or generic metric results as parts of a whole", () => {
    const elevenRows: AssistantResult["rows"] = Array.from({ length: 11 }, (_, index) => [
      `Line ${index + 1}`,
      index + 1,
    ]);
    expect(recommendQueryChart(result(["line", "output"], elevenRows), "占比")?.type).toBe("bar");
    expect(
      recommendQueryChart(
        {
          columns: ["line", "output"],
          rows: [
            ["L1", 1],
            ["L2", 2],
          ],
          truncated: true,
          row_filtered: false,
          kind: "metric",
          sql_evidence: null,
        },
        "占比",
      )?.type,
    ).toBe("bar");
    expect(
      recommendQueryChart(
        result(
          ["line", "metric_value"],
          [
            ["L1", 0.96],
            ["L2", 0.84],
          ],
        ),
        "what percentage of units passed by line",
      )?.type,
    ).toBe("bar");
  });

  it("ignores measures containing non-finite values instead of blocking valid measures", () => {
    const chart = recommendQueryChart(
      result(
        ["plant", "output", "target"],
        [
          ["A", 1, 2],
          ["B", 3, Number.NaN],
        ],
      ),
    );
    expect(chart?.type).toBe("bar");
    if (chart?.type !== "bar") throw new Error("expected bar chart");
    expect(chart.series).toEqual([{ measure: "output", values: [3, 1] }]);
  });

  it.each([
    result(
      ["plant", "output"],
      [
        ["A", 1],
        ["A", 2],
      ],
    ),
    result(
      ["plant", "output"],
      [
        ["A", 1],
        ["B", null],
      ],
    ),
    result(
      ["plant", "line", "output"],
      [
        ["A", "L1", 2],
        ["B", "L2", 4],
      ],
    ),
    result(["measure"], [[1], [2]]),
  ] satisfies AssistantResult[])("keeps ambiguous or unsafe results as tables: %#", (input) => {
    expect(recommendQueryChart(input, "占比")).toBeUndefined();
  });
});
