<script setup lang="ts">
import { useForm } from "vee-validate";
import { useI18n } from "vue-i18n";
import { z } from "zod";
import { FormControl, FormField, FormItem, FormLabel, FormMessage } from "~/components/ui/form";
import { Input } from "~/components/ui/input";
import { NumberField, NumberFieldContent, NumberFieldInput } from "~/components/ui/number-field";
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "~/components/ui/select";
import { toTypedSchema } from "~/lib/form-schema";
import { stripEmpty } from "~/utils/stripEmpty";

defineProps<{ dataSources: { id: string; name: string }[] }>();

const { t } = useI18n();

const OBJECT_TYPES = ["table", "view", "routine", "trigger", "event"] as const;
const DETAIL_LEVELS = ["names", "summary", "full_ddl"] as const;

const schema = z.object({
  data_source_id: z
    .string()
    .min(1, t("mcpService.toolTest.requiredHint", { name: t("common.dataSource") })),
  object_type: z.enum(OBJECT_TYPES),
  pattern: z.string(),
  schema: z.string(),
  detail_level: z.enum(DETAIL_LEVELS),
  limit: z.number().int().min(1).max(200).optional(),
  offset: z.number().int().min(0),
});

const { values, validate } = useForm({
  validationSchema: toTypedSchema(schema),
  initialValues: {
    data_source_id: "",
    object_type: "routine" as const,
    pattern: "",
    schema: "",
    detail_level: "summary" as const,
    limit: undefined,
    offset: 0,
  },
});

defineExpose({
  validate: async () => (await validate()).valid,
  getArgs: () =>
    stripEmpty({
      data_source_id: values.data_source_id,
      object_type: values.object_type,
      pattern: values.pattern?.trim() || undefined,
      schema: values.schema?.trim() || undefined,
      detail_level: values.detail_level,
      limit: values.limit,
      offset: values.offset || undefined,
    }),
});
</script>

<template>
  <form class="flex flex-col gap-3" @submit.prevent>
    <FormField v-slot="{ componentField }" name="data_source_id">
      <FormItem>
        <FormLabel>{{ t("common.dataSource") }}</FormLabel>
        <Select v-bind="componentField">
          <FormControl>
            <SelectTrigger class="w-full">
              <SelectValue :placeholder="t('mcpService.toolTest.dataSourcePlaceholder')" />
            </SelectTrigger>
          </FormControl>
          <SelectContent>
            <SelectItem v-for="ds in dataSources" :key="ds.id" :value="ds.id">
              {{ ds.name }}
            </SelectItem>
          </SelectContent>
        </Select>
        <FormMessage />
      </FormItem>
    </FormField>
    <FormField v-slot="{ componentField }" name="object_type">
      <FormItem>
        <FormLabel>{{ t("mcpService.toolTest.objectType") }}</FormLabel>
        <Select v-bind="componentField">
          <FormControl>
            <SelectTrigger class="w-full"><SelectValue /></SelectTrigger>
          </FormControl>
          <SelectContent>
            <SelectItem v-for="type in OBJECT_TYPES" :key="type" :value="type">
              {{ t(`mcpService.toolTest.objectTypes.${type}`) }}
            </SelectItem>
          </SelectContent>
        </Select>
      </FormItem>
    </FormField>
    <FormField v-slot="{ componentField }" name="pattern">
      <FormItem>
        <FormLabel>{{ t("mcpService.toolTest.objectPattern") }}</FormLabel>
        <FormControl>
          <Input
            v-bind="componentField"
            :placeholder="t('mcpService.toolTest.objectPatternPlaceholder')"
          />
        </FormControl>
      </FormItem>
    </FormField>
    <FormField v-slot="{ componentField }" name="schema">
      <FormItem>
        <FormLabel>{{ t("mcpService.toolTest.objectSchema") }}</FormLabel>
        <FormControl>
          <Input
            v-bind="componentField"
            :placeholder="t('mcpService.toolTest.objectSchemaPlaceholder')"
          />
        </FormControl>
      </FormItem>
    </FormField>
    <FormField v-slot="{ componentField }" name="detail_level">
      <FormItem>
        <FormLabel>{{ t("mcpService.toolTest.detailLevel") }}</FormLabel>
        <Select v-bind="componentField">
          <FormControl>
            <SelectTrigger class="w-full"><SelectValue /></SelectTrigger>
          </FormControl>
          <SelectContent>
            <SelectItem v-for="level in DETAIL_LEVELS" :key="level" :value="level">
              {{ t(`mcpService.toolTest.detailLevels.${level}`) }}
            </SelectItem>
          </SelectContent>
        </Select>
      </FormItem>
    </FormField>
    <div class="grid grid-cols-2 gap-3">
      <FormField v-slot="{ componentField }" name="limit">
        <FormItem>
          <FormLabel>{{ t("mcpService.toolTest.objectLimit") }}</FormLabel>
          <NumberField v-bind="componentField" :min="1" :max="200">
            <NumberFieldContent>
              <FormControl>
                <NumberFieldInput :placeholder="t('mcpService.toolTest.objectLimitPlaceholder')" />
              </FormControl>
            </NumberFieldContent>
          </NumberField>
          <FormMessage />
        </FormItem>
      </FormField>
      <FormField v-slot="{ componentField }" name="offset">
        <FormItem>
          <FormLabel>{{ t("mcpService.toolTest.objectOffset") }}</FormLabel>
          <NumberField v-bind="componentField" :min="0">
            <NumberFieldContent>
              <FormControl>
                <NumberFieldInput />
              </FormControl>
            </NumberFieldContent>
          </NumberField>
          <FormMessage />
        </FormItem>
      </FormField>
    </div>
  </form>
</template>
