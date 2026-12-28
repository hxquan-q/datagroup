<script setup lang="ts">
import SearchSelect from "~/components/common/SearchSelect.vue";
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
const { columnLoadingFor, columnOptionsFor, columnFailedFor, ensureColumnsLoaded } =
  useTablePicker();
</script>

<template>
  <FormField v-slot="{ errorMessage }" :name="`tables[${index}].column`">
    <FormItem>
      <FormLabel>{{ t("mcpService.toolTest.fieldColumn") }}</FormLabel>
      <FormControl>
        <SearchSelect
          v-model="column"
          :aria-label="errorMessage"
          :placeholder="t('mcpService.toolTest.columnPlaceholder')"
          clearable
          :disabled="!source.data_source_id || !source.table"
          :loading="columnLoadingFor(source)"
          :options="columnOptionsFor(source)"
          :error="columnFailedFor(source) ? t('common.loadFailed') : undefined"
          @retry="ensureColumnsLoaded(source)"
          @change="$emit('change')"
        />
      </FormControl>
      <FormMessage />
    </FormItem>
  </FormField>
</template>
