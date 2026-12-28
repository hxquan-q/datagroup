<script setup lang="ts">
import { Textarea } from "~/components/ui/textarea";
import { Input } from "~/components/ui/input";
import { useId, useTemplateRef } from "vue";
import { useI18n } from "vue-i18n";
import FormFieldRows from "~/components/common/FormFieldRows.vue";

defineProps<{ includeCode?: boolean; disabled?: boolean; compact?: boolean }>();
const code = defineModel<string | undefined>("code");
const name = defineModel<string>("name", { required: true });
const description = defineModel<string | undefined>("description");
const { t } = useI18n();
const id = useId();
const nameInput = useTemplateRef<InstanceType<typeof Input>>("name-input");
defineExpose({ focusName: () => nameInput.value?.focus() });
</script>

<template>
  <FormFieldRows
    v-slot="{ formItemProps }"
    class="identity-fields"
    :class="{ 'identity-fields--compact': compact }"
    :element-plus="compact"
  >
    <el-form-item
      v-if="includeCode"
      v-bind="formItemProps"
      :label="t('mcpService.serviceCode')"
      prop="code"
      :for="id + '-code'"
    >
      <Input
        :id="id + '-code'"
        v-model="code"
        :aria-label="t('mcpService.serviceCode')"
        :disabled="disabled"
        :aria-describedby="id + '-code-hint'"
        maxlength="64"
      /><span class="ml-auto text-xs tabular-nums text-text-muted"
        >{{ code?.length ?? 0 }} / 64</span
      >
      <p :id="id + '-code-hint'" class="identity-hint">
        {{ t("mcpService.configuration.codeHint") }}
      </p>
    </el-form-item>
    <el-form-item v-bind="formItemProps" :label="t('common.name')" prop="name" :for="id + '-name'">
      <Input
        :id="id + '-name'"
        ref="name-input"
        v-model="name"
        :aria-label="t('common.name')"
        :disabled="disabled"
        :placeholder="t('common.placeholder.name')"
        maxlength="64"
      /><span class="ml-auto text-xs tabular-nums text-text-muted"
        >{{ name?.length ?? 0 }} / 64</span
      >
    </el-form-item>
    <el-form-item
      v-bind="formItemProps"
      :label="t('common.description')"
      prop="description"
      :for="id + '-description'"
    >
      <Textarea
        :id="id + '-description'"
        v-model="description"
        :aria-label="t('common.description')"
        :disabled="disabled"
        :placeholder="t('common.placeholder.description')"
        :rows="compact ? 6 : 5"
        maxlength="500"
      /><span class="ml-auto text-xs tabular-nums text-text-muted"
        >{{ description?.length ?? 0 }} / 500</span
      >
    </el-form-item>
  </FormFieldRows>
</template>

<style scoped>
.identity-fields {
  display: grid;
  width: min(100%, 38rem);
  min-width: 0;
  gap: 20px;
}

.identity-fields--compact {
  display: block;
  width: 100%;
}

.identity-fields :deep(.ep-form-item) {
  margin-bottom: 0;
}

.identity-hint {
  margin: 5px 0 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.5;
}
</style>
