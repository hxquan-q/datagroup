<script setup lang="ts">
import { computed, reactive, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import { Button } from "~/components/ui/button";
import { RadioGroup, RadioGroupItem } from "~/components/ui/radio-group";
import { LoaderCircle } from "@lucide/vue";
import {
  Dialog,
  DialogContent,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "~/components/ui/dialog";
import type { FormInstance, FormRules } from "element-plus";
import type { DataScopeAccessMode, DataScopeItem } from "~/api/mcp-service";
import { getSchemas } from "~/api/datasource";
import { notifyError } from "~/api/http";
import { accessModeOf, normalizeAllowedSchemas } from "~/utils/data-scope";

const { t } = useI18n();
let opener: HTMLElement | null = null;

function rememberOpener() {
  opener = document.activeElement instanceof HTMLElement ? document.activeElement : null;
}

interface Props {
  modelValue: boolean;
  item: DataScopeItem | null;
  saving?: boolean;
}

interface Emits {
  (e: "update:modelValue", value: boolean): void;
  (e: "confirm", payload: { access_mode: DataScopeAccessMode; allowed_schemas: string[] }): void;
}

const props = defineProps<Props>();
const emit = defineEmits<Emits>();

const visible = computed({
  get: () => props.modelValue,
  set: (value) => emit("update:modelValue", value),
});

const formRef = ref<FormInstance>();
const loadingSchemas = ref(false);
const schemaOptions = ref<string[]>([]);

const form = reactive<{
  access_mode: DataScopeAccessMode;
  allowed_schemas: string[];
}>({
  access_mode: "IMPORTED_TABLES",
  allowed_schemas: [],
});

const isSchemaScope = computed(() => form.access_mode === "SCHEMA_SCOPE");

const modeOptions = computed(() => [
  {
    value: "IMPORTED_TABLES" as const,
    label: t("mcpService.dataScope.modeImported"),
    description: t("mcpService.dataScope.modeImportedDesc"),
  },
  {
    value: "SCHEMA_SCOPE" as const,
    label: t("mcpService.dataScope.modeSchemaScope"),
    description: t("mcpService.dataScope.modeSchemaScopeDesc"),
  },
]);

const rules: FormRules = {
  allowed_schemas: [
    {
      validator: (_rule: unknown, value: string[], callback: (error?: Error) => void) => {
        if (isSchemaScope.value && (!value || value.length === 0)) {
          callback(new Error(t("mcpService.dataScope.allowedSchemasRequired")));
          return;
        }
        callback();
      },
      trigger: "change",
    },
  ],
};

const loadSchemas = async () => {
  if (!props.item) return;

  loadingSchemas.value = true;
  try {
    const schemas = await getSchemas(props.item.reference_id);
    schemaOptions.value = Array.from(
      new Set([...normalizeAllowedSchemas(schemas), ...form.allowed_schemas]),
    );
  } catch (error) {
    console.error("Failed to load schemas:", error);
    notifyError(error, t("mcpService.dataScope.schemaLoadFailed"));
    schemaOptions.value = [...form.allowed_schemas];
  } finally {
    loadingSchemas.value = false;
  }
};

watch(
  () => props.modelValue,
  (open) => {
    if (!open || !props.item) return;

    form.access_mode = accessModeOf(props.item);
    form.allowed_schemas = isSchemaScope.value
      ? normalizeAllowedSchemas(props.item.allowed_schemas)
      : [];
    schemaOptions.value = [...form.allowed_schemas];
    formRef.value?.clearValidate();
    loadSchemas();
  },
  { immediate: true },
);

watch(
  () => form.access_mode,
  () => formRef.value?.clearValidate("allowed_schemas"),
);

const handleCancel = () => {
  visible.value = false;
};

const handleConfirm = async () => {
  if (!props.item || !formRef.value) return;

  try {
    const valid = await formRef.value.validate();
    if (!valid) return;
  } catch {
    return;
  }

  emit("confirm", {
    access_mode: form.access_mode,
    allowed_schemas:
      form.access_mode === "SCHEMA_SCOPE" ? normalizeAllowedSchemas(form.allowed_schemas) : [],
  });
};
</script>

<template>
  <Dialog v-model:open="visible">
    <DialogContent
      class="max-h-[92dvh] w-[calc(100%-1.5rem)] max-w-[540px] min-w-0 grid-cols-1 gap-4 overflow-y-auto p-4 sm:p-5"
      :aria-describedby="undefined"
      @pointer-down-outside.prevent
      @open-auto-focus="rememberOpener"
      @close-auto-focus.prevent="opener?.focus()"
    >
      <DialogHeader class="pr-6">
        <DialogTitle>{{ t("mcpService.dataScope.accessDialogTitle") }}</DialogTitle>
      </DialogHeader>

      <el-form ref="formRef" :model="form" :rules="rules" label-position="top">
        <el-form-item :label="t('mcpService.dataScope.accessMode')">
          <RadioGroup
            v-model="form.access_mode"
            orientation="vertical"
            class="w-full"
            :aria-label="t('mcpService.dataScope.accessMode')"
          >
            <label
              v-for="option in modeOptions"
              :key="option.value"
              class="flex cursor-pointer items-start gap-3"
            >
              <RadioGroupItem :value="option.value" class="mt-1" />
              <span class="flex min-w-0 flex-1 flex-col gap-0.5">
                <span class="text-body font-medium">{{ option.label }}</span>
                <span class="text-xs text-muted-foreground">{{ option.description }}</span>
              </span>
            </label>
          </RadioGroup>
        </el-form-item>

        <el-form-item
          v-if="isSchemaScope"
          prop="allowed_schemas"
          :label="t('mcpService.dataScope.allowedSchemas')"
        >
          <el-select
            v-model="form.allowed_schemas"
            :teleported="false"
            multiple
            filterable
            allow-create
            default-first-option
            clearable
            collapse-tags
            collapse-tags-tooltip
            :max-collapse-tags="3"
            class="w-full"
            :loading="loadingSchemas"
            :placeholder="t('mcpService.dataScope.allowedSchemasPlaceholder')"
          >
            <el-option
              v-for="schema in schemaOptions"
              :key="schema"
              :label="schema"
              :value="schema"
            />
            <template #empty>
              <div class="px-3 py-4 text-center text-xs text-[var(--ep-text-color-secondary)]">
                {{ loadingSchemas ? t("common.loading") : t("mcpService.dataScope.noSchemas") }}
              </div>
            </template>
          </el-select>
        </el-form-item>
      </el-form>

      <DialogFooter>
        <Button type="button" variant="outline" :disabled="saving" @click="handleCancel">
          {{ t("common.cancel") }}
        </Button>
        <Button type="button" :disabled="saving" :aria-busy="saving" @click="handleConfirm">
          <LoaderCircle
            v-if="saving"
            class="animate-spin motion-reduce:animate-none"
            aria-hidden="true"
          />
          {{ t("common.confirm") }}
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>
</template>
