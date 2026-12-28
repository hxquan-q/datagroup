<script setup lang="ts">
import { reactive } from "vue";
import { useI18n } from "vue-i18n";
import type { McpQaOutcome } from "~/api/mcp-qa-log";
import { stripEmpty } from "~/utils/stripEmpty";

const { t } = useI18n();

const OUTCOMES: McpQaOutcome[] = ["answered", "partial", "clarification", "failed"];

const form = reactive({
  question: "",
  answer_summary: "",
  client_app: "",
  outcome: "" as "" | McpQaOutcome,
  knowledge_gaps: "",
});
const errors = reactive({ question: "", answer_summary: "" });

function validate() {
  errors.question = form.question.trim()
    ? ""
    : t("mcpService.toolTest.requiredHint", { name: t("mcpService.toolTest.sessionQuestion") });
  errors.answer_summary = form.answer_summary.trim()
    ? ""
    : t("mcpService.toolTest.requiredHint", { name: t("mcpService.toolTest.sessionAnswer") });
  return !errors.question && !errors.answer_summary;
}

defineExpose({
  validate: () => Promise.resolve(validate()),
  getArgs: () =>
    stripEmpty({
      question: form.question.trim(),
      answer_summary: form.answer_summary.trim(),
      client_app: form.client_app.trim(),
      outcome: form.outcome || undefined,
      knowledge_gaps: form.knowledge_gaps.trim(),
    }),
});
</script>

<template>
  <el-form label-position="top" size="small">
    <el-form-item
      :label="t('mcpService.toolTest.sessionQuestion')"
      required
      :error="errors.question"
    >
      <el-input v-model="form.question" type="textarea" :rows="2" @input="errors.question = ''" />
    </el-form-item>
    <el-form-item
      :label="t('mcpService.toolTest.sessionAnswer')"
      required
      :error="errors.answer_summary"
    >
      <el-input
        v-model="form.answer_summary"
        type="textarea"
        :rows="3"
        @input="errors.answer_summary = ''"
      />
    </el-form-item>
    <el-form-item :label="t('mcpService.toolTest.sessionClientApp')">
      <el-input
        v-model="form.client_app"
        :placeholder="t('mcpService.qaLogs.clientAppPlaceholder')"
      />
    </el-form-item>
    <el-form-item :label="t('mcpService.toolTest.sessionOutcome')">
      <el-select v-model="form.outcome" clearable class="w-full" :teleported="false">
        <el-option
          v-for="item in OUTCOMES"
          :key="item"
          :label="t(`mcpService.qaLogs.outcomes.${item}`)"
          :value="item"
        />
      </el-select>
    </el-form-item>
    <el-form-item :label="t('mcpService.toolTest.sessionKnowledgeGaps')">
      <el-input v-model="form.knowledge_gaps" type="textarea" :rows="2" />
    </el-form-item>
  </el-form>
</template>
