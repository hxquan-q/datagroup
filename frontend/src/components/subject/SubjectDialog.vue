<script setup lang="ts">
import { Input } from "~/components/ui/input";
import { ref, computed, watch, nextTick, useId } from "vue";
import { LoaderCircle } from "@lucide/vue";
import { Button } from "~/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "~/components/ui/dialog";
import { Textarea } from "~/components/ui/textarea";
import { toast } from "vue-sonner";
import { useI18n } from "vue-i18n";
import type { FormInstance, FormRules } from "element-plus";
import type { SubjectVO, CreateSubjectRequest, UpdateSubjectRequest } from "~/api/subject";
import { useQuery } from "@tanstack/vue-query";
import { refDebounced } from "@vueuse/core";
import { datasourceKeys } from "~/api/query-keys";
import { createSubject, updateSubject } from "~/api/subject";
import { listDataSources } from "~/api/datasource";
import AliasEditor from "~/components/common/AliasEditor.vue";
import { notifyError } from "~/api/http";

const { t } = useI18n();
const aliasEditor = ref<InstanceType<typeof AliasEditor>>();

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

let opener: HTMLElement | null = null;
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
    datasourcePickerOpen.value = false;
    if (newVal) {
      opener = document.activeElement instanceof HTMLElement ? document.activeElement : null;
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
      toast.success(t("subject.updateSuccess"));
    } else {
      await createSubject(formData.value);
      toast.success(t("subject.createSuccess"));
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

function setOpen(open: boolean) {
  if (!submitting.value) visible.value = open;
}

function onPickerEscape(event: KeyboardEvent) {
  if (datasourcePickerOpen.value || event.isComposing) return;
  event.preventDefault();
  event.stopPropagation();
  setOpen(false);
}
</script>

<template>
  <Dialog :open="visible" @update:open="setOpen">
    <DialogContent
      :aria-describedby="undefined"
      class="max-h-[92dvh] w-[calc(100%-2rem)] max-w-[560px] overflow-y-auto p-4 sm:p-5"
      :class="{ '[&>button:last-child]:hidden': submitting }"
      @pointer-down-outside.prevent
      @close-auto-focus.prevent="opener?.focus()"
    >
      <DialogHeader class="pr-5 text-left">
        <DialogTitle>{{ isEdit ? t("subject.editTitle") : t("subject.createTitle") }}</DialogTitle>
      </DialogHeader>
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
          <Input
            v-model="formData.name"
            :placeholder="t('common.placeholder.name')"
            maxlength="64"
          /><span class="ml-auto text-xs tabular-nums text-text-muted"
            >{{ formData.name?.length ?? 0 }} / 64</span
          >
        </el-form-item>

        <el-form-item :label="t('common.aliases')">
          <fieldset
            class="m-0 min-w-0 max-w-full border-0 p-0"
            :disabled="submitting"
            :aria-label="t('common.aliases')"
          >
            <AliasEditor ref="aliasEditor" v-model="formData.aliases" />
          </fieldset>
        </el-form-item>

        <el-form-item :label="t('common.description')">
          <Textarea
            v-model="formData.description"
            :aria-label="t('common.description')"
            :disabled="submitting"
            :placeholder="t('common.placeholder.description')"
            :rows="3"
            maxlength="500"
          />
        </el-form-item>

        <el-form-item :label="t('subject.datasource')" prop="datasource_id">
          <el-select
            v-model="formData.datasource_id"
            :placeholder="t('subject.selectDatasource')"
            :disabled="isEdit || submitting"
            :teleported="false"
            :aria-label="t('subject.datasource')"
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
            class="subject-datasource-picker w-full"
            @visible-change="datasourcePickerOpen = $event"
            @keydown.esc.capture="onPickerEscape"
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
                <Button
                  type="button"
                  variant="outline"
                  class="max-md:min-h-11"
                  :disabled="submitting"
                  @mousedown.prevent
                  @click.stop="sources.refetch()"
                >
                  {{ t("common.refresh") }}
                </Button>
              </div>
            </template>
          </el-select>
        </el-form-item>
      </el-form>
      <DialogFooter>
        <Button type="button" variant="outline" :disabled="submitting" @click="setOpen(false)">
          {{ t("common.cancel") }}
        </Button>
        <Button type="submit" :disabled="submitting" :form="formId">
          <LoaderCircle v-if="submitting" class="motion-safe:animate-spin" aria-hidden="true" />
          {{ isEdit ? t("common.update") : t("common.create") }}
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>
</template>

<style scoped>
.subject-datasource-picker :deep(.ep-select__popper) {
  position: static !important;
  inset: auto !important;
  width: 100% !important;
  max-width: 100%;
  margin-top: 6px;
}
</style>
