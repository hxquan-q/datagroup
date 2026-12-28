<script setup lang="ts">
import { useI18n } from "vue-i18n";
import { FormControl, FormField, FormItem, FormLabel, FormMessage } from "~/components/ui/form";
import { Textarea } from "~/components/ui/textarea";
import {
  TagsInput,
  TagsInputInput,
  TagsInputItem,
  TagsInputItemDelete,
  TagsInputItemText,
} from "~/components/ui/tags-input";

defineProps<{ index: number }>();
const description = defineModel<string>("description", { required: true });
const aliases = defineModel<string[]>("aliases", { required: true });
const { t } = useI18n();
</script>

<template>
  <FormField :name="`tables[${index}].description`">
    <FormItem>
      <FormLabel>{{ t("common.description") }}</FormLabel>
      <FormControl>
        <Textarea
          v-model="description"
          :rows="2"
          maxlength="500"
          :placeholder="t('mcpService.toolTest.descriptionPlaceholder')"
        />
      </FormControl>
      <FormMessage />
    </FormItem>
  </FormField>
  <FormField :name="`tables[${index}].aliases`">
    <FormItem>
      <FormLabel>{{ t("common.aliases") }}</FormLabel>
      <TagsInput v-model="aliases">
        <TagsInputItem v-for="alias in aliases" :key="alias" :value="alias">
          <TagsInputItemText />
          <TagsInputItemDelete :aria-label="t('common.delete')" />
        </TagsInputItem>
        <FormControl>
          <TagsInputInput :placeholder="t('mcpService.toolTest.aliasesPlaceholder')" />
        </FormControl>
      </TagsInput>
      <FormMessage />
    </FormItem>
  </FormField>
</template>
