<script setup lang="ts">
import { shallowRef, watch } from "vue";
import VChart from "vue-echarts";
import { use, type EChartsCoreOption } from "echarts/core";
import { GridComponent, LegendComponent, TooltipComponent } from "echarts/components";
import { CanvasRenderer } from "echarts/renderers";
import { useEchartsTheme } from "~/components/chart/xiaoaiEchartsTheme";

use([CanvasRenderer, GridComponent, TooltipComponent, LegendComponent]);

const props = withDefaults(
  defineProps<{
    option: EChartsCoreOption;
    variant: "bar" | "bar-line";
    height?: string;
    loading?: boolean;
  }>(),
  {
    height: "280px",
    loading: false,
  },
);
const ready = shallowRef(false);
const theme = useEchartsTheme();
watch(
  () => props.variant,
  async (variant, _previous, onCleanup) => {
    let cancelled = false;
    onCleanup(() => {
      cancelled = true;
    });
    ready.value = false;
    const { BarChart, LineChart } = await import("echarts/charts");
    use(variant === "bar-line" ? [BarChart, LineChart] : [BarChart]);
    if (!cancelled) ready.value = true;
  },
  { immediate: true },
);
</script>

<template>
  <VChart
    v-if="ready"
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
