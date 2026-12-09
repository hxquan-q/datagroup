<script setup lang="ts">
import { reactive } from "vue";
import { useI18n } from "vue-i18n";
import { stripEmpty } from "~/utils/stripEmpty";

defineProps<{ dataSources: { id: string; name: string }[] }>();

const { t } = useI18n();

const OBJECT_TYPES = ["table", "view", "routine", "trigger", "event"] as const;
const DETAIL_LEVELS = ["names", "summary", "full_ddl"] as const;

const form = reactive({
  data_source_id: "",
  object_type: "routine" as (typeof OBJECT_TYPES)[number],
  pattern: "",
  schema: "",
  detail_level: "summary" as (typeof DETAIL_LEVELS)[number],
});
const errors = reactive({ data_source_id: "" });

function validate() {
  errors.data_source_id = form.data_source_id
    ? ""
    : t("mcpService.toolTest.requiredHint", { name: t("common.dataSource") });
  return !errors.data_source_id;
}

defineExpose({
  validate: () => Promise.resolve(validate()),
  getArgs: () =>
    stripEmpty({
      data_source_id: form.data_source_id,
      object_type: form.object_type,
      pattern: form.pattern.trim() || undefined,
      schema: form.schema.trim() || undefined,
      detail_level: form.detail_level,
    }),
});
</script>

<template>
  <el-form label-position="top" size="small">
    <el-form-item :label="t('common.dataSource')" required :error="errors.data_source_id">
      <el-select
        v-model="form.data_source_id"
        size="small"
        class="w-full"
        :placeholder="t('mcpService.toolTest.dataSourcePlaceholder')"
        filterable
        @change="errors.data_source_id = ''"
      >
        <el-option v-for="ds in dataSources" :key="ds.id" :label="ds.name" :value="ds.id" />
      </el-select>
    </el-form-item>
    <el-form-item :label="t('mcpService.toolTest.objectType')" required>
      <el-select v-model="form.object_type" size="small" class="w-full">
        <el-option
          v-for="type in OBJECT_TYPES"
          :key="type"
          :label="t(`mcpService.toolTest.objectTypes.${type}`)"
          :value="type"
        />
      </el-select>
    </el-form-item>
    <el-form-item :label="t('mcpService.toolTest.objectPattern')">
      <el-input
        v-model="form.pattern"
        :placeholder="t('mcpService.toolTest.objectPatternPlaceholder')"
      />
    </el-form-item>
    <el-form-item :label="t('mcpService.toolTest.objectSchema')">
      <el-input
        v-model="form.schema"
        :placeholder="t('mcpService.toolTest.objectSchemaPlaceholder')"
      />
    </el-form-item>
    <el-form-item :label="t('mcpService.toolTest.detailLevel')">
      <el-select v-model="form.detail_level" size="small" class="w-full">
        <el-option
          v-for="level in DETAIL_LEVELS"
          :key="level"
          :label="t(`mcpService.toolTest.detailLevels.${level}`)"
          :value="level"
        />
      </el-select>
    </el-form-item>
  </el-form>
</template>
