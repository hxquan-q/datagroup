<script setup lang="ts">
import { NumberField } from "~/components/ui/number-field";
import {
  Select,
  SelectTrigger,
  SelectValue,
  SelectItem,
  SelectContent,
} from "~/components/ui/select";
import { Input } from "~/components/ui/input";
import { TagsInput } from "~/components/ui/tags-input";
import { Textarea } from "~/components/ui/textarea";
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
      <Input
        v-model="form.metric"
        :placeholder="t('mcpService.toolTest.metricPlaceholder')"
        @input="errors.metric = ''"
      />
    </el-form-item>
    <el-form-item :label="t('mcpService.toolTest.metricArguments')" :error="errors.argumentsJson">
      <Textarea
        v-model="form.argumentsJson"
        :rows="8"
        spellcheck="false"
        class="font-mono"
        @input="errors.argumentsJson = ''"
      />
    </el-form-item>
    <el-form-item :label="t('mcpService.toolTest.dimensions')">
      <TagsInput
        v-model="form.dimensions"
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
        <Input v-model.trim="form.startTime" @input="errors.window = ''" />
      </el-form-item>
      <el-form-item :label="t('mcpService.toolTest.trendEnd')" required>
        <Input v-model.trim="form.endTime" @input="errors.window = ''" />
      </el-form-item>
    </template>
    <el-form-item :label="t('mcpService.toolTest.metricSort')">
      <div class="flex w-full gap-2">
        <el-select v-model="form.sortField" clearable :teleported="false">
          <el-option v-for="field in sortFields" :key="field" :value="field" :label="field" />
        </el-select>
        <Select v-if="form.sortField" v-model="form.sortDirection"
          ><SelectTrigger class="max-w-36"><SelectValue /></SelectTrigger
          ><SelectContent
            ><SelectItem value="asc">{{ t("mcpService.toolTest.sortAscending") }}</SelectItem
            ><SelectItem value="desc">{{
              t("mcpService.toolTest.sortDescending")
            }}</SelectItem></SelectContent
          ></Select
        >
      </div>
    </el-form-item>
    <el-form-item :label="t('mcpService.toolTest.metricLimit')">
      <NumberField v-model="form.limit" :min="1" :max="1000" />
    </el-form-item>
  </el-form>
</template>
