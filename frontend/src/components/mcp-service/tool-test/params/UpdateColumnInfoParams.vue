<script setup lang="ts">
import { useI18n } from "vue-i18n";
import { FormControl, FormField, FormItem, FormLabel, FormMessage } from "~/components/ui/form";
import { useTablePicker } from "~/composables/useTablePicker";

defineProps<{
  index: number;
  source: { data_source_id: string; schema: string; table: string };
}>();
defineEmits<{ change: [] }>();
const column = defineModel<string>("column", { required: true });
const { t } = useI18n();
const { columnLoadingFor, columnOptionsFor } = useTablePicker();
</script>

<template>
  <FormField v-slot="{ errorMessage }" :name="`tables[${index}].column`">
    <FormItem>
      <FormLabel>{{ t("mcpService.toolTest.fieldColumn") }}</FormLabel>
      <FormControl>
        <el-select
          v-model="column"
          :aria-label="errorMessage"
          :teleported="false"
          :placeholder="t('mcpService.toolTest.columnPlaceholder')"
          filterable
          clearable
          value-on-clear=""
          :disabled="!source.data_source_id || !source.table"
          :loading="columnLoadingFor(source)"
          @change="$emit('change')"
        >
          <el-option v-for="c in columnOptionsFor(source)" :key="c" :label="c" :value="c" />
        </el-select>
      </FormControl>
      <FormMessage />
    </FormItem>
  </FormField>
</template>
