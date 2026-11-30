import { expect, it } from "vitest";
import { mapChartTokens } from "../xiaoaiEchartsTheme";

it("maps CSS palette, typography, axes and tooltip tokens to ECharts defaults", () => {
  const tokens: Record<string, string> = {
    "--chart-blue": " #5374ae ",
    "--chart-teal": "#1a747b",
    "--chart-violet": "#6750a7",
    "--chart-green": "#368365",
    "--chart-amber": "#a26a23",
    "--chart-slate": "#667b90",
    "--font-mono": ' "Test Mono", monospace ',
    "--font-size-support": "12px",
    "--ink-secondary": "#476171",
    "--ink-primary": "#182332",
    "--stroke-default": "#ccd4dd",
    "--stroke-strong": "#aabbcc",
    "--surface-default": "#fafbfc",
  };
  const theme = mapChartTokens({ getPropertyValue: (name) => tokens[name] ?? "" });
  expect(theme.color).toEqual(["#5374ae", "#1a747b", "#6750a7", "#368365", "#a26a23", "#667b90"]);
  expect(theme.textStyle).toEqual({
    fontFamily: '"Test Mono", monospace',
    fontSize: 12,
    color: "#476171",
  });
  expect(theme.categoryAxis.axisLabel).toEqual(theme.textStyle);
  expect(theme.categoryAxis.axisLine.lineStyle.color).toBe("#aabbcc");
  expect(theme.valueAxis.splitLine.lineStyle).toEqual({ color: "#ccd4dd", type: "dashed" });
  expect(theme.tooltip).toMatchObject({
    backgroundColor: "#fafbfc",
    borderColor: "#aabbcc",
    textStyle: { color: "#182332", fontSize: 12 },
  });
});
