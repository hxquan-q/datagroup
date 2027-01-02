import { describe, expect, it } from "vitest";
import type { AssistantResult } from "~/api/assistantChat";
import { parseExactJson } from "~/utils/decimal";
import { sortRows } from "~/components/assistant/queryResultTable";
import { recommendQueryChart } from "../queryResultChart";

const result = (
  columns: string[],
  rows: AssistantResult["rows"],
  evidence?: AssistantResult["evidence"],
): AssistantResult => ({
  columns,
  rows,
  truncated: false,
  row_filtered: false,
  kind: "metric",
  evidence,
  sql_evidence: null,
});

describe("query result chart recommendation", () => {
  it("keeps a single time period in the table even when the question requests a trend", () => {
    const week = result(["bucket_start", "metric_value"], [["2026-12-14", 50]]);
    expect(recommendQueryChart(week)).toBeUndefined();
    expect(recommendQueryChart(week, "weekly trend")).toBeUndefined();
  });

  it("counts distinct periods before charting grouped metrics", () => {
    const columns = ["bucket_start", "line", "metric_value"];
    const evidence = {
      code: "units",
      dimensions: ["line"],
      time_grain: "week" as const,
      filters: {},
    };
    const lines = [
      ["2026-12-14", "A", 31],
      ["2026-12-14", "B", 19],
    ];
    const workshop = [["2026-12-14", 2, 50]];
    for (const rows of [lines, workshop]) {
      expect(recommendQueryChart(result(columns, rows, evidence), "trend")).toBeUndefined();
    }
  });

  it("compares numeric grouping keys as categories without rounding long identifiers", () => {
    const rows = parseExactJson<AssistantResult["rows"]>(
      "[[9007199254740993,71],[9007199254740992,79]]",
    );
    const evidence = { code: "units", dimensions: ["line"], filters: {} };
    const input = result(["LINE", "metric_value"], rows, evidence);
    expect(recommendQueryChart(input, "compare", ["Line", "Units"])).toEqual({
      type: "bar",
      dimension: "Line",
      categories: ["9007199254740992", "9007199254740993"],
      series: [{ measure: "Units", values: [79, 71] }],
      sampled: false,
    });
    expect(recommendQueryChart(input, "lowest first")).toMatchObject({
      categories: ["9007199254740993", "9007199254740992"],
    });
    expect(recommendQueryChart(result(input.columns, [[1001, 71]], evidence))).toBeUndefined();
  });

  it("treats identifiers as labels and preserves chronological fiscal years", () => {
    const by = (name: string, a: string, b: string) =>
      result(
        [name, "metric_value"],
        [
          [a, 30],
          [b, 12],
        ],
        { code: "units", dimensions: [name], filters: {} },
      );
    expect(recommendQueryChart(by("line_code", "1001-01", "1001-02"))?.type).toBe("bar");
    expect(recommendQueryChart(by("line", "1001", "1002"))?.type).toBe("bar");
    expect(recommendQueryChart(by("fiscal_year", "2026", "2025"), "yearly trend")).toMatchObject({
      type: "line",
      categories: ["2025", "2026"],
    });
    expect(recommendQueryChart(by("fiscal_year", "2026", "2025"), "ranking")?.type).toBe("bar");
  });

  it("uses the executed dimension to align each series by date and leaves absent cells empty", () => {
    const input = result(
      ["bucket_start", "line", "metric_value"],
      [
        ["2026-12-19", 1001, 10],
        ["2026-12-17", 1002, 7],
        ["2026-12-17", 1001, 0],
        ["2026-12-18", 1001, 11],
        ["2026-12-19", 1002, 12],
      ],
      { code: "units", dimensions: ["line"], filters: {}, time_grain: "day" },
    );
    expect(recommendQueryChart(input, "trend", ["Date", "Line", "Units"])).toEqual({
      type: "line",
      dimension: "Date",
      categories: ["2026-12-17", "2026-12-18", "2026-12-19"],
      grouped: { dimension: "Line", metric: "Units" },
      series: [
        { measure: "1001", values: [0, 11, 10] },
        { measure: "1002", values: [7, null, 12] },
      ],
      sampled: false,
    });
    expect(input.rows[0]).toEqual(["2026-12-19", 1001, 10]);
  });

  it.each([
    ["day", "2024-02-28", "2024-02-29", "2024-03-01"],
    ["week", "2026-12-28", "2027-01-04", "2027-01-11"],
    ["month", "2026-12-01", "2027-01-01", "2027-02-01"],
  ] as const)(
    "leaves an empty %s when no group reported a value",
    (time_grain, first, missing, last) => {
      for (const dimensions of [[], ["line"]]) {
        const line = dimensions.length ? ["A"] : [];
        const input = result(
          ["bucket_start", ...dimensions, "metric_value"],
          [
            [last, ...line, 0],
            [first, ...line, 11],
          ],
          { code: "units", dimensions, filters: {}, time_grain },
        );
        expect(recommendQueryChart(input)).toMatchObject({
          type: "line",
          categories: [first, missing, last],
          series: [{ values: [11, null, 0] }],
          sampled: false,
        });
        expect(input.rows).toHaveLength(2);
      }
    },
  );

  it("does not infer a missing date from a truncated set of observations", () => {
    const dates = result(
      ["bucket_start", "metric_value"],
      [
        ["2026-12-17", 100],
        ["2026-12-19", 95],
      ],
      { code: "qty", dimensions: [], filters: {}, time_grain: "day" },
    );
    expect(recommendQueryChart({ ...dates, truncated: true })).toBeUndefined();
  });

  it("keeps ambiguous groups, incomplete trends and unsafe totals in the table", () => {
    const columns = ["bucket_start", "line", "metric_value"];
    const evidence = { code: "qty", dimensions: ["line"], filters: {}, time_grain: "day" as const };
    const rows = [
      ["2026-12-17", "A", 10],
      ["2026-12-18", "A", 12],
    ];
    const grouped = result(columns, rows, evidence);
    const unsafe = parseExactJson<AssistantResult["rows"]>(
      '[["2026-12-17","A",9007199254740993],["2026-12-18","A",12]]',
    );
    for (const input of [
      { ...grouped, truncated: true },
      result(columns, [...rows, rows[0]], evidence),
      result(columns, [rows[0], ["2026-12-18", null, 15]], evidence),
      result(columns, [rows[0], ["2026-12-18", " A", 15]], evidence),
      result(
        columns,
        [
          ["2026-12-17", 1001, 12],
          ["2026-12-18", "1001", 15],
        ],
        evidence,
      ),
      result(columns, [rows[0], ["invalid", "A", 15]], evidence),
      result(columns, unsafe, evidence),
      result(columns, rows, { ...evidence, dimensions: ["line", "shift"] }),
      result(columns, rows, { ...evidence, dimensions: ["zone"] }),
      result(
        columns,
        [...rows, ...["B", "C", "D", "E"].map((v) => ["2026-12-18", v, 5])],
        evidence,
      ),
    ]) {
      expect(recommendQueryChart(input)).toBeUndefined();
    }
  });

  it("labels metric trends while still selecting charts from the original fields", () => {
    const values = result(
      ["bucket_start", "metric_value"],
      [
        ["2026-12-19", 18],
        ["2026-12-18", 12],
      ],
    );
    expect(recommendQueryChart(values, "trend", ["Period start", "Completed units"])).toMatchObject(
      {
        type: "line",
        dimension: "Period start",
        categories: ["2026-12-18", "2026-12-19"],
        series: [{ measure: "Completed units", values: [12, 18] }],
      },
    );
    const grouped = result(
      ["line", "metric_value"],
      [
        ["A", 0.2],
        ["B", 0.8],
      ],
    );
    expect(recommendQueryChart(grouped, "show share", ["Line", "Quantity"])).toMatchObject({
      type: "bar",
      dimension: "Line",
      series: [{ measure: "Quantity", values: [0.8, 0.2] }],
    });
    expect(grouped.columns).toEqual(["line", "metric_value"]);
  });

  it("orders offset timestamps and sub-second points on the same time line as the table", () => {
    const input = result(
      ["time", "output"],
      [
        ["2026-01-01T22:00:00.000000002Z", 30],
        ["2026-01-02T01:00:00+04:00", 10],
        ["2026-01-01T22:00:00.000000001Z", 20],
      ],
    );
    const chart = recommendQueryChart(input, "产量趋势");
    expect(chart).toMatchObject({
      type: "line",
      categories: [
        "2026-01-02T01:00:00+04:00",
        "2026-01-01T22:00:00.000000001Z",
        "2026-01-01T22:00:00.000000002Z",
      ],
      series: [{ measure: "output", values: [10, 20, 30] }],
    });
    const sorted = sortRows(input, { column: 0, direction: "asc" }, "zh");
    expect(recommendQueryChart(input)).toMatchObject({
      type: "line",
      categories: sorted.map(([time]) => time),
    });
  });

  it("keeps an imprecise JSON measure in the table only", () => {
    const rows = parseExactJson<AssistantResult["rows"]>(
      '[["A",9007199254740993],["B",9007199254740992]]',
    );
    expect(recommendQueryChart(result(["line", "amount"], rows))).toBeUndefined();
  });

  it("does not substitute another quantity for a missing or unplottable measure", () => {
    const rows = parseExactJson<AssistantResult["rows"]>(
      '[["A",9007199254740993,10],["B",9007199254740992,15]]',
    );
    const columns = ["产线", "合格数", "投入数"];
    expect(recommendQueryChart(result(columns, rows), "合格数占比")).toBeUndefined();
    const counts = [
      ["A", 8, 10],
      ["B", 12, 15],
    ];
    expect(recommendQueryChart(result(columns, counts), "不合格数占比")).toBeUndefined();
    expect(
      recommendQueryChart(result(["产线", "合格数", "不合格数"], counts), "不合格数占比"),
    ).toMatchObject({ type: "pie", measure: "不合格数", values: [15, 10] });
    expect(
      recommendQueryChart(result(["产线", "合格数", "不合格数"], counts), "合格数和不合格数占比")
        ?.type,
    ).toBe("bar");
  });

  it("ranks timestamps by the named measure when a ranking was requested", () => {
    const input = result(
      ["时间", "产量", "耗时"],
      [
        ["2026-02-01T00:00:00Z", 20, 1],
        ["2026-01-01T00:00:00Z", 10, 2],
      ],
    );
    for (const question of [
      "耗时最小的日期排名",
      "按日统计，耗时最小的日期排名",
      "列出产量和耗时，按耗时从最小到最大排名",
    ]) {
      expect(recommendQueryChart(input, question)).toMatchObject({
        type: "bar",
        categories: ["2026-02-01T00:00:00Z", "2026-01-01T00:00:00Z"],
        series: [{ measure: "耗时", values: [1, 2] }],
      });
    }
  });

  it("orders Chinese dates and leaves invalid offsets out of automatic trend charts", () => {
    const rows = [
      ["2026年11月", 11],
      ["2026年3月", 3],
    ];
    expect(recommendQueryChart(result(["month", "qty"], rows))).toMatchObject({
      type: "line",
      categories: ["2026年3月", "2026年11月"],
    });
    const invalid = [
      ["2026-01-01T00:00:00+26:00", 1],
      ["2026-01-02T00:00:00Z", 2],
    ];
    expect(recommendQueryChart(result(["label", "qty"], invalid))?.type).toBe("bar");
  });

  it("uses the requested quantity for a share, including when a rate comes first", () => {
    const input = result(
      ["产线", "合格率", "合格数", "投入数"],
      [
        ["A", 0.8, 8, 10],
        ["B", 0.8, 24, 30],
      ],
    );
    expect(recommendQueryChart(input, "各产线合格数占比")).toMatchObject({
      type: "pie",
      measure: "合格数",
      labels: ["B", "A"],
      values: [24, 8],
    });
    expect(recommendQueryChart(input, "各产线投入数占比")).toMatchObject({
      type: "pie",
      measure: "投入数",
      values: [30, 10],
    });
    expect(recommendQueryChart(input, "各产线合格率占比")?.type).toBe("bar");
    expect(recommendQueryChart(input, "各产线占比")?.type).toBe("bar");
  });

  it.each(["合格率", "良率（%）", "passRate", "yield", "percentage", "ratio"])(
    "does not add up rates in %s to draw a pie",
    (name) => {
      const input = result(
        ["line", name],
        [
          ["A", 0.95],
          ["B", 0.75],
        ],
      );
      expect(recommendQueryChart(input, "各产线占比")?.type).toBe("bar");
    },
  );

  it("keeps a zero total out of a pie", () => {
    const input = result(
      ["line", "output"],
      [
        ["A", 0],
        ["B", 0],
      ],
    );
    expect(recommendQueryChart(input, "share by line")?.type).toBe("bar");
  });

  it("matches English column names as words", () => {
    const input = result(
      ["region", "age", "sales"],
      [
        ["North", 12, 200],
        ["South", 8, 600],
      ],
    );
    expect(recommendQueryChart(input, "percentage of sales by region")).toMatchObject({
      type: "pie",
      measure: "sales",
      values: [600, 200],
    });
  });

  it("ranks the smallest values first before applying the category limit", () => {
    const rows = Array.from({ length: 18 }, (_, index) => [`L${18 - index}`, 18 - index]);
    const chart = recommendQueryChart(result(["产线", "耗时"], rows), "耗时排名，最小的排第一");
    expect(chart?.type).toBe("bar");
    if (chart?.type !== "bar") throw new Error("expected bar chart");
    expect(chart.categories).toHaveLength(15);
    expect(chart.categories[0]).toBe("L1");
    expect(chart.series[0].values).toEqual(Array.from({ length: 15 }, (_, i) => i + 1));
  });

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
