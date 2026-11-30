import { describe, expect, it } from "vitest";
import type { AssistantResult } from "~/api/assistantChat";
import { selectQueryBar } from "../queryResultChart";

const select = (columns: string[], rows: AssistantResult["rows"]) =>
  selectQueryBar({ columns, rows, truncated: false });

describe("query result charts", () => {
  it("plots all categorical values, including zero and negative measures", () => {
    expect(
      select(
        ["plant_id", "Plant", "Output"],
        [
          [1, "Taipei", 100],
          [2, "Taichung", 0],
          [3, "Tainan", -20],
        ],
      ),
    ).toEqual({
      measure: "Output",
      category: "Plant",
      labels: ["Taipei", "Taichung", "Tainan"],
      values: [100, 0, -20],
    });
  });

  it.each([
    [
      ["plantId", "Plant"],
      [
        [1, "A"],
        [2, "B"],
      ],
    ],
    [
      ["id", "Plant"],
      [
        [1, "A"],
        [2, "B"],
      ],
    ],
    [["Measure"], [[1], [2]]],
    [
      ["Plant", "Output"],
      [
        ["A", 1],
        [" A ", 2],
      ],
    ],
    [
      ["Plant", "Output"],
      [
        ["A", 1],
        ["B", null],
      ],
    ],
    [
      ["Plant", "Output"],
      [
        ["A", 1],
        ["B", Number.NaN],
      ],
    ],
    [
      ["Plant", "Output", "Target"],
      [
        ["A", 1, 2],
        ["B", 3, 4],
      ],
    ],
    [
      ["Plant", "Line", "Output"],
      [
        ["A", "L1", 2],
        ["B", "L2", 4],
      ],
    ],
    [["Plant", "Output"], [["A", 1]]],
    [["Plant", "Output"], Array.from({ length: 13 }, (_, i) => [`Plant ${i}`, i])],
  ] satisfies [string[], AssistantResult["rows"]][])(
    "keeps ambiguous results as tables: %s",
    (columns, rows) => {
      expect(select(columns, rows)).toBeUndefined();
    },
  );
});
