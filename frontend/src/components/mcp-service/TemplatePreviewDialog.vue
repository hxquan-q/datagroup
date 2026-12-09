<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, reactive, ref, watch } from "vue";
import { ElMessage } from "element-plus";
import { useI18n } from "vue-i18n";
import { notifyError } from "~/api/http";
import { previewTemplate } from "~/api/template-preview";
import ParameterInput from "./ParameterInput.vue";

const { t } = useI18n();

const props = defineProps<{
  modelValue: boolean;
  template: string;
  mode: "TEXT" | "SQL";
  parameters: { name: string; type?: string; description?: string; required?: boolean }[];
}>();
const emit = defineEmits<{
  (e: "update:modelValue", v: boolean): void;
}>();

const previewValues = reactive(new Map<string, unknown>());
function booleanChoice(name: string) {
  const value = previewValues.get(name);
  return typeof value === "boolean" ? value : "";
}
const values = computed(() =>
  Object.fromEntries(
    props.parameters
      .filter((p) => p.name)
      .map(({ name }) => {
        const value = previewValues.get(name);
        return [name, value === "" || value == null ? null : value];
      }),
  ),
);
const result = ref<string | null>(null);
const loading = ref(false);
let activePreview: AbortController | undefined;

function clearPreview() {
  activePreview?.abort();
  activePreview = undefined;
  loading.value = false;
  result.value = null;
}

watch([values, () => props.template, () => props.mode], clearPreview, { flush: "sync" });
onBeforeUnmount(clearPreview);

watch(
  () => props.modelValue,
  (visible) => {
    clearPreview();
    if (visible) previewValues.clear();
  },
);

const doPreview = async () => {
  const hasValue = Object.values(values.value).some((value) => value !== null);
  if (!hasValue && (props.mode === "SQL" || props.parameters.length > 0)) {
    ElMessage.warning(t("mcpService.tool.previewEmptyValues"));
    return;
  }

  if (loading.value) return;
  const controller = new AbortController();
  activePreview = controller;
  loading.value = true;
  try {
    const resp = await previewTemplate(
      {
        mode: props.mode,
        template: props.template,
        values: values.value,
      },
      controller.signal,
    );
    if (controller.signal.aborted) return;
    result.value = resp.rendered;
    await nextTick();
    if (!controller.signal.aborted)
      resultRef.value?.scrollIntoView({ behavior: "smooth", block: "start" });
  } catch (e) {
    if (!controller.signal.aborted) notifyError(e, t("common.operationFailed"));
  } finally {
    if (activePreview === controller) {
      activePreview = undefined;
      loading.value = false;
    }
  }
};

const resultRef = ref<HTMLElement>();
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    :title="t('mcpService.tool.previewTitle')"
    width="600px"
    :close-on-click-modal="false"
    append-to-body
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div class="dialog-body-scroll overflow-y-auto">
      <div class="flex flex-col gap-5">
        <!-- Template preview -->
        <div
          class="p-3 px-4 bg-[var(--ep-fill-color-light)] rounded-md font-mono text-body leading-relaxed whitespace-pre-wrap [overflow-wrap:anywhere] text-[var(--ep-text-color-regular)] max-h-40 overflow-y-auto"
        >
          {{ template }}
        </div>

        <!-- Parameters -->
        <el-form v-if="parameters.length > 0" label-position="top" class="max-w-[320px]">
          <el-form-item
            v-for="p in parameters"
            :key="p.name"
            :label="p.name"
            :required="p.required"
          >
            <el-radio-group
              v-if="p.type === 'Boolean'"
              :model-value="booleanChoice(p.name)"
              :aria-label="p.name"
              class="preview-boolean"
              @update:model-value="previewValues.set(p.name, $event)"
            >
              <el-radio-button value="">{{ t("mcpService.tool.annotationUnset") }}</el-radio-button>
              <el-radio-button :value="true">{{
                t("mcpService.tool.annotationYes")
              }}</el-radio-button>
              <el-radio-button :value="false">{{
                t("mcpService.tool.annotationNo")
              }}</el-radio-button>
            </el-radio-group>
            <ParameterInput
              v-else
              :parameter="p"
              :model-value="previewValues.get(p.name)"
              :placeholder="t('mcpService.tool.previewParamPlaceholder')"
              @update:model-value="previewValues.set(p.name, $event)"
            />
          </el-form-item>
        </el-form>

        <!-- Rendered result -->
        <div v-if="result !== null" ref="resultRef" aria-live="polite">
          <div class="mb-1.5 flex items-center justify-between gap-3">
            <span class="text-xs text-[var(--ep-text-color-secondary)]">
              {{ t("mcpService.tool.previewTextResult") }}
            </span>
            <CopyButton
              v-if="result"
              :text="result"
              :label="t('common.copyNamed', { name: t('mcpService.tool.previewTextResult') })"
            />
          </div>
          <pre
            v-if="result"
            class="m-0 max-h-60 overflow-y-auto whitespace-pre-wrap [overflow-wrap:anywhere] rounded-[var(--radius-control)] border border-[var(--ep-border-color-lighter)] bg-[var(--ep-fill-color-lighter)] px-4 py-3 font-mono text-xs leading-relaxed text-[var(--ep-text-color-regular)]"
            >{{ result }}</pre>
          <p v-else class="text-sm text-muted-foreground">
            {{ t("mcpService.tool.previewEmptyResult") }}
          </p>
        </div>
      </div>
    </div>

    <template #footer>
      <el-button @click="emit('update:modelValue', false)">{{ t("common.cancel") }}</el-button>
      <el-button type="primary" :loading="loading" @click="doPreview">
        {{ t("mcpService.tool.previewRun") }}
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.dialog-body-scroll {
  max-height: calc(85vh - 180px);
}
@media (width < 768px) {
  .preview-boolean :deep(.ep-radio-button__inner) {
    display: inline-flex;
    min-height: 44px;
    align-items: center;
  }
}
</style>
