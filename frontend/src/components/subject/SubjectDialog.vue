<script setup lang="ts">
import { ref, computed, watch, nextTick, useId } from "vue";
import { ElMessage } from "element-plus";
import { useI18n } from "vue-i18n";
import type { FormInstance, FormRules } from "element-plus";
import type { SubjectVO, CreateSubjectRequest, UpdateSubjectRequest } from "~/api/subject";
import { useQuery } from "@tanstack/vue-query";
import { refDebounced } from "@vueuse/core";
import { datasourceKeys } from "~/api/query-keys";
import { createSubject, updateSubject } from "~/api/subject";
import { listDataSources } from "~/api/datasource";
import SubjectAliasEditor from "./SubjectAliasEditor.vue";
import { notifyError } from "~/api/http";

const { t } = useI18n();
const aliasEditor = ref<InstanceType<typeof SubjectAliasEditor>>();

interface Props {
  modelValue: boolean;
  subject?: SubjectVO | null;
}

interface Emits {
  (e: "update:modelValue", value: boolean): void;
  (e: "success"): void;
}

const props = defineProps<Props>();
const emit = defineEmits<Emits>();

const formRef = ref<FormInstance>();
const submitting = ref(false);

const formId = useId();
const formData = ref<CreateSubjectRequest & { aliases: string[] }>({
  name: "",
  description: "",
  datasource_id: "",
  aliases: [],
});

const visible = computed({
  get: () => props.modelValue,
  set: (value) => emit("update:modelValue", value),
});

const isEdit = computed(() => !!props.subject);

const datasourcePickerOpen = ref(false);
const search = ref("");
const keyword = refDebounced(search, 300);
const searchPending = computed(() => search.value !== keyword.value);
const sources = useQuery({
  queryKey: computed(() => datasourceKeys.list(1, 20, keyword.value)),
  queryFn: ({ queryKey: [, , { page, size, keyword }], signal }) =>
    listDataSources(page, size, keyword || undefined, signal),
  enabled: computed(() => visible.value && !isEdit.value && !searchPending.value),
  meta: { inlineError: true },
  staleTime: 0,
});
const searchFailed = computed(() => !searchPending.value && sources.isError.value);
const datasources = computed(() =>
  searchPending.value || searchFailed.value ? [] : (sources.data.value?.data ?? []),
);
function retryOnEnter(event: KeyboardEvent) {
  if (
    !datasourcePickerOpen.value ||
    !searchFailed.value ||
    event.isComposing ||
    event.keyCode === 229
  )
    return;
  event.preventDefault();
  event.stopPropagation();
  void sources.refetch();
}

function searchDatasources(value: string) {
  search.value = value.trim();
}

const rules = computed<FormRules>(() => ({
  name: [
    { required: true, message: t("common.required", { name: t("common.name") }), trigger: "blur" },
    { min: 1, max: 64, message: t("common.nameLengthError"), trigger: "blur" },
  ],
  datasource_id: [
    {
      required: true,
      message: t("common.selectRequired", { name: t("subject.datasource") }),
      trigger: "change",
    },
  ],
}));

watch(
  () => props.subject,
  (newVal) => {
    if (newVal) {
      formData.value = {
        name: newVal.name,
        description: newVal.description || "",
        datasource_id: newVal.datasource_id,
        aliases: newVal.aliases ? [...newVal.aliases] : [],
      };
    } else {
      resetForm();
    }
  },
  { immediate: true },
);

watch(
  () => props.modelValue,
  (newVal) => {
    search.value = "";
    if (newVal) {
      if (!props.subject) {
        resetForm();
      }
      nextTick(() => {
        formRef.value?.clearValidate();
      });
    }
  },
);

function resetForm() {
  formData.value = {
    name: "",
    description: "",
    datasource_id: "",
    aliases: [],
  };
  formRef.value?.clearValidate();
}

const handleSubmit = async () => {
  if (aliasEditor.value?.editing || submitting.value || !formRef.value) return;
  submitting.value = true;
  try {
    if (!(await formRef.value.validate().catch(() => false))) return;
    if (isEdit.value) {
      const updateData: UpdateSubjectRequest = {
        name: formData.value.name,
        description: formData.value.description,
        aliases: formData.value.aliases,
      };
      await updateSubject(props.subject!.id, updateData);
      ElMessage.success(t("subject.updateSuccess"));
    } else {
      await createSubject(formData.value);
      ElMessage.success(t("subject.createSuccess"));
    }

    emit("success");
    visible.value = false;
  } catch (error) {
    console.error("Submit failed:", error);
    notifyError(error, t("common.operationFailed"));
  } finally {
    submitting.value = false;
  }
};

const handleCancel = () => {
  visible.value = false;
};
</script>

<template>
  <el-dialog
    v-model="visible"
    :title="isEdit ? t('subject.editTitle') : t('subject.createTitle')"
    width="min(560px, calc(100vw - 32px))"
    :close-on-click-modal="false"
    :close-on-press-escape="!submitting"
    :show-close="!submitting"
    destroy-on-close
  >
    <el-form
      :id="formId"
      ref="formRef"
      :disabled="submitting"
      :model="formData"
      :rules="rules"
      label-position="top"
      @submit.prevent="handleSubmit"
    >
      <el-form-item :label="t('common.name')" prop="name">
        <el-input
          v-model="formData.name"
          :placeholder="t('common.placeholder.name')"
          maxlength="64"
          show-word-limit
        />
      </el-form-item>

      <el-form-item :label="t('common.aliases')">
        <fieldset
          class="m-0 min-w-0 max-w-full border-0 p-0"
          :disabled="submitting"
          :aria-label="t('common.aliases')"
        >
          <SubjectAliasEditor ref="aliasEditor" v-model="formData.aliases" />
        </fieldset>
      </el-form-item>

      <el-form-item :label="t('common.description')">
        <el-input
          v-model="formData.description"
          :placeholder="t('common.placeholder.description')"
          type="textarea"
          :rows="3"
          maxlength="500"
        />
      </el-form-item>

      <el-form-item :label="t('subject.datasource')" prop="datasource_id">
        <el-select
          v-model="formData.datasource_id"
          :placeholder="t('subject.selectDatasource')"
          :disabled="isEdit"
          :loading="!isEdit && (searchPending || sources.isFetching.value)"
          :debounce="0"
          :no-data-text="
            t(
              searchFailed
                ? 'common.loadFailed'
                : search
                  ? 'common.noSearchResults'
                  : 'datasource.emptyList',
            )
          "
          filterable
          remote
          :remote-method="searchDatasources"
          class="w-full"
          @visible-change="datasourcePickerOpen = $event"
          @keydown.enter.capture="retryOnEnter"
        >
          <el-option
            v-if="subject"
            :value="subject.datasource_id"
            :label="subject.datasource_name || subject.datasource_id"
          />
          <template v-else>
            <el-option v-for="ds in datasources" :key="ds.id" :label="ds.name" :value="ds.id" />
          </template>
          <template v-if="searchFailed" #empty>
            <div class="flex flex-wrap items-center gap-2 px-3 py-2 text-sm" role="status">
              {{ t("datasource.catalog.loadFailed") }}
              <el-button class="max-md:min-h-11" @mousedown.prevent @click.stop="sources.refetch()">
                {{ t("common.refresh") }}
              </el-button>
            </div>
          </template>
        </el-select>
      </el-form-item>
    </el-form>

    <template #footer>
      <el-button :disabled="submitting" @click="handleCancel">{{ t("common.cancel") }}</el-button>
      <el-button type="primary" :loading="submitting" :form="formId" native-type="submit">
        {{ isEdit ? t("common.update") : t("common.create") }}
      </el-button>
    </template>
  </el-dialog>
</template>
