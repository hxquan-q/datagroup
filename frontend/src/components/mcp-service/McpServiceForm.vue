<script setup lang="ts">
import { ref } from "vue";
import { useI18n } from "vue-i18n";
import type { FormInstance, FormRules } from "element-plus";
import type { McpServicePayload } from "~/api/mcp-service";
import McpServiceIdentityFields from "./McpServiceIdentityFields.vue";

const { t } = useI18n();

const modelValue = defineModel<McpServicePayload>({ required: true });

const formRef = ref<FormInstance>();

const rules: FormRules = {
  code: [
    {
      required: true,
      message: t("mcpService.codeRequired"),
      trigger: ["blur", "change"],
    },
    {
      pattern: /^[a-z0-9][a-z0-9_-]*$/,
      message: t("mcpService.codeFormatError"),
      trigger: ["blur", "change"],
    },
    {
      min: 1,
      max: 64,
      message: t("mcpService.codeFormatError"),
      trigger: ["blur", "change"],
    },
  ],
  name: [
    {
      required: true,
      message: t("common.required", { name: t("common.name") }),
      trigger: ["blur", "change"],
    },
    {
      min: 1,
      max: 64,
      message: t("common.nameLengthError"),
      trigger: ["blur", "change"],
    },
  ],
};

const validate = async () => {
  if (!formRef.value) return false;
  try {
    await formRef.value.validate();
    return true;
  } catch {
    return false;
  }
};

const resetValidation = () => {
  formRef.value?.clearValidate();
};

defineExpose({
  validate,
  resetValidation,
});
</script>

<template>
  <el-form
    ref="formRef"
    :model="modelValue"
    :rules="rules"
    label-position="top"
    class="mcp-service-form"
    @submit.prevent
  >
    <McpServiceIdentityFields
      v-model:code="modelValue.code"
      v-model:name="modelValue.name"
      v-model:description="modelValue.description"
      include-code
    />
  </el-form>
</template>
