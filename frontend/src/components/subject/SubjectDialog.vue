<script setup lang="ts">
import { ref, computed, watch, nextTick, useId, onBeforeUnmount } from "vue";
import { ElMessage } from "element-plus";
import { Button } from "~/components/ui/button";
import { useI18n } from "vue-i18n";
import type { FormInstance, FormRules } from "element-plus";
import type { SubjectVO, CreateSubjectRequest, UpdateSubjectRequest } from "~/api/subject";
import type { DatasourceVO } from "~/api/datasource";
import { createSubject, updateSubject } from "~/api/subject";
import { listDataSources } from "~/api/datasource";
import { notifyError } from "~/api/http";

const { t } = useI18n();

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
const datasources = ref<DatasourceVO[]>([]);
const datasourceLoading = ref(false);
const failedKeyword = ref<string>();
const datasourcePickerOpen = ref(false);

const formData = ref<CreateSubjectRequest>({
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
    if (newVal) {
      if (!props.subject) {
        resetForm();
      }
      nextTick(() => {
        formRef.value?.clearValidate();
      });
      void loadDatasources(++searchVersion);
    } else {
      invalidateSearch();
    }
  },
);

let searchTimer: ReturnType<typeof setTimeout> | null = null;

let searchVersion = 0;

function invalidateSearch() {
  if (searchTimer) clearTimeout(searchTimer);
  return ++searchVersion;
}

async function loadDatasources(version: number, keyword = "") {
  failedKeyword.value = undefined;
  try {
    datasourceLoading.value = true;
    const response = await listDataSources(1, 20, keyword || undefined);
    if (version !== searchVersion) return;
    const list = response.data || [];

    if (formData.value.datasource_id) {
      const exists = list.some((ds) => ds.id === formData.value.datasource_id);
      if (!exists) {
        const selectedName = props.subject?.datasource_name || formData.value.datasource_id;
        list.unshift({
          id: formData.value.datasource_id,
          name: selectedName,
          type: "",
          jdbc_url: "",
          username: "",
          created_at: "",
          updated_at: "",
        });
      }
    }
    datasources.value = list;
  } catch (error) {
    if (version !== searchVersion) return;
    if (!isEdit.value) datasources.value = [];
    if (isEdit.value || !keyword) {
      notifyError(error, t("common.loadFailed"));
    } else {
      failedKeyword.value = keyword;
    }
  } finally {
    if (version === searchVersion) datasourceLoading.value = false;
  }
}

function onSearchDatasources(query: string) {
  failedKeyword.value = undefined;
  const version = invalidateSearch();
  datasourceLoading.value = true;
  searchTimer = setTimeout(() => {
    void loadDatasources(version, query.trim());
  }, 300);
}

function retryDatasourceSearch(event: Event) {
  if (failedKeyword.value === undefined) return;
  if (
    event instanceof KeyboardEvent &&
    (!datasourcePickerOpen.value || event.isComposing || event.keyCode === 229)
  )
    return;
  event.preventDefault();
  event.stopPropagation();
  void loadDatasources(invalidateSearch(), failedKeyword.value);
}

onBeforeUnmount(invalidateSearch);

function resetForm() {
  formData.value = {
    name: "",
    description: "",
    datasource_id: "",
    aliases: [],
  };
  formRef.value?.clearValidate();
}

const addAliasId = useId();
const newAlias = ref("");
const newAliasInputVisible = ref(false);
const newAliasInputRef = ref();

const showNewAliasInput = () => {
  newAliasInputVisible.value = true;
  nextTick(() => {
    newAliasInputRef.value?.focus();
  });
};

const handleNewAliasConfirm = () => {
  const value = newAlias.value.trim();
  if (value && !formData.value.aliases?.includes(value)) {
    if (!formData.value.aliases) {
      formData.value.aliases = [];
    }
    formData.value.aliases.push(value);
  }
  newAlias.value = "";
  newAliasInputVisible.value = false;
};

async function cancelNewAlias(event: Event) {
  if (isEdit.value) return;
  event.stopPropagation();
  if (event instanceof KeyboardEvent && (event.isComposing || event.keyCode === 229)) return;
  event.preventDefault();
  newAlias.value = "";
  newAliasInputVisible.value = false;
  await nextTick();
  document.getElementById(addAliasId)?.focus();
}

const removeAlias = (alias: string) => {
  formData.value.aliases = formData.value.aliases?.filter((a) => a !== alias) || [];
};

const handleSubmit = async () => {
  try {
    await formRef.value?.validate();
  } catch {
    return;
  }

  try {
    submitting.value = true;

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
  >
    <el-form ref="formRef" :model="formData" :rules="rules" label-position="top" @submit.prevent>
      <el-form-item :label="t('common.name')" prop="name">
        <el-input
          v-model="formData.name"
          :placeholder="t('common.placeholder.name')"
          maxlength="64"
          show-word-limit
        />
      </el-form-item>

      <el-form-item :label="t('common.aliases')">
        <div class="flex gap-2 flex-wrap">
          <el-tag
            v-for="alias in formData.aliases"
            :key="alias"
            closable
            :disable-transitions="false"
            @close="removeAlias(alias)"
          >
            {{ alias }}
          </el-tag>
          <el-input
            v-if="newAliasInputVisible"
            ref="newAliasInputRef"
            v-model="newAlias"
            class="w-20"
            size="small"
            @keydown.esc="cancelNewAlias"
            @keyup.enter="handleNewAliasConfirm"
            @blur="handleNewAliasConfirm"
          />
          <el-button v-else :id="addAliasId" size="small" @click="showNewAliasInput">
            + {{ t("common.aliases") }}
          </el-button>
        </div>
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
          :loading="datasourceLoading"
          filterable
          remote
          :debounce="0"
          :remote-method="onSearchDatasources"
          @visible-change="datasourcePickerOpen = $event"
          @keydown.enter.capture="retryDatasourceSearch"
          class="w-full"
        >
          <el-option v-for="ds in datasources" :key="ds.id" :label="ds.name" :value="ds.id" />
          <template v-if="failedKeyword !== undefined" #empty>
            <div role="status" class="flex flex-wrap items-center gap-2 px-3 py-2 text-sm">
              {{ t("datasource.catalog.loadFailed") }}
              <Button
                type="button"
                variant="outline"
                class="max-md:min-h-11"
                @mousedown.prevent
                @click="retryDatasourceSearch"
              >
                {{ t("common.refresh") }}
              </Button>
            </div>
          </template>
        </el-select>
      </el-form-item>
    </el-form>

    <template #footer>
      <el-button @click="handleCancel">{{ t("common.cancel") }}</el-button>
      <el-button type="primary" :loading="submitting" @click="handleSubmit">
        {{ isEdit ? t("common.update") : t("common.create") }}
      </el-button>
    </template>
  </el-dialog>
</template>
