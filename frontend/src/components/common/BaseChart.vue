<script setup lang="ts">
import { shallowRef, useTemplateRef, watch } from "vue";
import VChart from "vue-echarts";
import { use, type EChartsCoreOption } from "echarts/core";
import { GridComponent, LegendComponent, TooltipComponent } from "echarts/components";
import { CanvasRenderer } from "echarts/renderers";
import { useEchartsTheme } from "~/components/chart/xiaoaiEchartsTheme";

use([CanvasRenderer, GridComponent, TooltipComponent, LegendComponent]);

const props = withDefaults(
  defineProps<{
    option: EChartsCoreOption;
    variant: "bar" | "bar-line" | "line" | "pie" | "scatter";
    height?: string;
    loading?: boolean;
  }>(),
  {
    height: "280px",
    loading: false,
  },
);
const ready = shallowRef(false);
const chart = useTemplateRef<InstanceType<typeof VChart>>("chart");
const theme = useEchartsTheme();
function pngDataUrl() {
  const backgroundColor = getComputedStyle(document.documentElement)
    .getPropertyValue("--surface-default")
    .trim();
  return chart.value?.getDataURL({ type: "png", pixelRatio: 2, backgroundColor });
}
defineExpose({ pngDataUrl });
watch(
  () => props.variant,
  async (variant, _previous, onCleanup) => {
    let cancelled = false;
    onCleanup(() => {
      cancelled = true;
    });
    ready.value = false;
    const { BarChart, LineChart, PieChart, ScatterChart } = await import("echarts/charts");
    if (variant === "bar-line") use([BarChart, LineChart]);
    else if (variant === "line") use([LineChart]);
    else if (variant === "pie") use([PieChart]);
    else if (variant === "scatter") use([ScatterChart]);
    else use([BarChart]);
    if (!cancelled) ready.value = true;
  },
  { immediate: true },
);
</script>

<template>
  <VChart
    v-if="ready"
    ref="chart"
    class="base-chart"
    :style="{ height }"
    :option="option"
    :theme="theme"
    :loading="loading"
    autoresize
  />
  <el-skeleton v-else :style="{ height }" :rows="3" animated />
</template>

<style scoped>
.base-chart {
  width: 100%;
}
</style>
