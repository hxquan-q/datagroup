<script setup lang="ts">
import { computed, reactive, watch } from "vue";
import { useI18n } from "vue-i18n";
import type { QueryMetricToolArguments } from "~/api/mcp-tool";

const { t } = useI18n();

const form = reactive({
  metric: "",
  argumentsJson: "{}",
  dimensions: [] as string[],
  timeGrain: "",
  startTime: "",
  endTime: "",
  sortField: "",
  sortDirection: "asc",
  limit: undefined as number | undefined,
});
const errors = reactive({ metric: "", argumentsJson: "", window: "" });
const grainLabels = computed(() => ({
  day: t("mcpService.toolTest.grain_day"),
  week: t("mcpService.toolTest.grain_week"),
  month: t("mcpService.toolTest.grain_month"),
}));
const sortFields = computed(() => [
  ...new Set(["metric_value", ...(form.timeGrain ? ["bucket_start"] : []), ...form.dimensions]),
]);
watch(sortFields, (fields) => {
  if (!fields.includes(form.sortField)) form.sortField = "";
});

function assertSafeIntegerLiterals(source: string) {
  let inString = false;
  let escaped = false;
  let quote = "";
  for (let i = 0; i < source.length; i++) {
    const ch = source[i];
    if (inString) {
      if (escaped) escaped = false;
      else if (ch === "\\") escaped = true;
      else if (ch === quote) inString = false;
      continue;
    }
    if (ch === '"' || ch === "'") {
      inString = true;
      quote = ch;
      continue;
    }
    if (!/[0-9]/.test(ch)) continue;
    const prev = source[i - 1] || "";
    if (/[A-Za-z0-9_.$]/.test(prev)) continue;
    let end = i + 1;
    while (end < source.length && /[0-9]/.test(source[end])) end++;
    if (end - i > 15 && source[end] !== ".") {
      throw new Error(t("mcpService.toolTest.metricArgumentsUnsafeInteger"));
    }
    i = end - 1;
  }
}

function parseMetricArguments() {
  let metricArguments: Record<string, any> = {};
  const raw = form.argumentsJson.trim();
  if (raw) {
    assertSafeIntegerLiterals(raw);
    const parsed = JSON.parse(raw);
    if (parsed == null || typeof parsed !== "object" || Array.isArray(parsed)) {
      throw new Error(t("mcpService.toolTest.metricArgumentsInvalid"));
    }
    metricArguments = parsed;
  }
  return metricArguments;
}

function validate() {
  errors.metric = form.metric.trim()
    ? ""
    : t("mcpService.toolTest.requiredHint", { name: t("mcpService.toolTest.metric") });
  errors.argumentsJson = "";
  try {
    parseMetricArguments();
  } catch (error) {
    errors.argumentsJson =
      error instanceof Error ? error.message : t("mcpService.toolTest.metricArgumentsInvalid");
  }
  errors.window =
    form.timeGrain && (!form.startTime || !form.endTime)
      ? t("mcpService.toolTest.trendWindowRequired")
      : "";
  return !errors.metric && !errors.argumentsJson && !errors.window;
}

defineExpose({
  validate: () => Promise.resolve(validate()),
  getArgs: (): QueryMetricToolArguments => {
    const metricArguments = parseMetricArguments();
    return {
      metric: form.metric.trim(),
      arguments: form.timeGrain
        ? { ...metricArguments, start_time: form.startTime, end_time: form.endTime }
        : metricArguments,
      dimensions: form.dimensions,
      ...(form.timeGrain ? { time_grain: form.timeGrain } : {}),
      ...(form.sortField
        ? { order_by: { field: form.sortField, direction: form.sortDirection } }
        : {}),
      ...(form.limit == null ? {} : { limit: form.limit }),
    };
  },
});
</script>

<template>
  <el-form label-position="top" size="small">
    <el-form-item :label="t('mcpService.toolTest.metric')" required :error="errors.metric">
      <el-input
        v-model="form.metric"
        :placeholder="t('mcpService.toolTest.metricPlaceholder')"
        @input="errors.metric = ''"
      />
    </el-form-item>
    <el-form-item :label="t('mcpService.toolTest.metricArguments')" :error="errors.argumentsJson">
      <el-input
        v-model="form.argumentsJson"
        type="textarea"
        :rows="8"
        spellcheck="false"
        class="font-mono"
        @input="errors.argumentsJson = ''"
      />
    </el-form-item>
    <el-form-item :label="t('mcpService.toolTest.dimensions')">
      <el-input-tag
        v-model="form.dimensions"
        size="small"
        class="w-full"
        :placeholder="t('mcpService.toolTest.dimensionsPlaceholder')"
      />
    </el-form-item>
    <el-form-item :label="t('mcpService.toolTest.timeGrain')">
      <el-select
        v-model="form.timeGrain"
        :teleported="false"
        clearable
        :placeholder="t('mcpService.toolTest.noTimeGrain')"
        @change="errors.window = ''"
      >
        <el-option
          v-for="(label, grain) in grainLabels"
          :key="grain"
          :value="grain"
          :label="label"
        />
      </el-select>
    </el-form-item>
    <template v-if="form.timeGrain">
      <el-form-item :label="t('mcpService.toolTest.trendStart')" required :error="errors.window">
        <el-input v-model.trim="form.startTime" @input="errors.window = ''" />
      </el-form-item>
      <el-form-item :label="t('mcpService.toolTest.trendEnd')" required>
        <el-input v-model.trim="form.endTime" @input="errors.window = ''" />
      </el-form-item>
    </template>
    <el-form-item :label="t('mcpService.toolTest.metricSort')">
      <div class="flex w-full gap-2">
        <el-select v-model="form.sortField" clearable :teleported="false">
          <el-option v-for="field in sortFields" :key="field" :value="field" :label="field" />
        </el-select>
        <el-select
          v-if="form.sortField"
          v-model="form.sortDirection"
          class="max-w-36"
          :teleported="false"
        >
          <el-option value="asc" :label="t('mcpService.toolTest.sortAscending')" />
          <el-option value="desc" :label="t('mcpService.toolTest.sortDescending')" />
        </el-select>
      </div>
    </el-form-item>
    <el-form-item :label="t('mcpService.toolTest.metricLimit')">
      <el-input-number v-model="form.limit" :min="1" :max="1000" :precision="0" />
    </el-form-item>
  </el-form>
</template>
