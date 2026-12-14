import { registerTheme } from "echarts/core";
import { useMutationObserver } from "@vueuse/core";
import { computed, ref } from "vue";

const palette = ["blue", "teal", "violet", "green", "amber", "slate"] as const;

function readToken(styles: Pick<CSSStyleDeclaration, "getPropertyValue">, name: string) {
  return styles.getPropertyValue(`--${name}`).trim();
}

export function mapChartTokens(styles: Pick<CSSStyleDeclaration, "getPropertyValue">) {
  const token = (name: string) => readToken(styles, name);
  const textStyle = {
    fontFamily: token("font-mono"),
    fontSize: Number.parseFloat(token("font-size-support")),
    color: token("ink-secondary"),
  };
  const axisLabel = { ...textStyle };
  const splitLine = { lineStyle: { color: token("stroke-default"), type: "dashed" } };
  return {
    color: palette.map((name) => token(`chart-${name}`)),
    textStyle,
    grid: { left: 16, right: 16, top: 28, bottom: 24, outerBoundsMode: "same" },
    categoryAxis: {
      axisLine: { lineStyle: { color: token("stroke-strong") } },
      axisTick: { show: false },
      axisLabel,
    },
    valueAxis: { axisLine: { show: false }, axisLabel, splitLine },
    legend: { textStyle },
    tooltip: {
      backgroundColor: token("surface-default"),
      borderColor: token("stroke-strong"),
      borderWidth: 1,
      textStyle: { ...textStyle, color: token("ink-primary") },
      padding: [8, 10],
    },
  };
}

const registered = new Set<string>();

export function useEchartsTheme() {
  const name = ref<string>();
  if (typeof document === "undefined") return name;
  const root = document.documentElement;
  function update() {
    const mode = root.classList.contains("dark") ? "xiaoai-dark" : "xiaoai-light";
    if (!registered.has(mode)) {
      registerTheme(mode, mapChartTokens(getComputedStyle(root)));
      registered.add(mode);
    }
    name.value = mode;
  }

  update();
  useMutationObserver(root, update, { attributes: true, attributeFilter: ["class"] });
  return name;
}

export function useChartSeriesColors() {
  const theme = useEchartsTheme();
  return computed(() => {
    if (!theme.value) return {};
    const styles = getComputedStyle(document.documentElement);
    return {
      primary: readToken(styles, "chart-blue"),
      success: readToken(styles, "chart-green"),
      danger: readToken(styles, "chart-red"),
      label: readToken(styles, "ink-secondary"),
    };
  });
}
