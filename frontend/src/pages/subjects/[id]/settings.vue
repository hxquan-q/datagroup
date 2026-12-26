<route lang="yaml">
meta:
  admin: true
</route>

<script setup lang="ts">
import { computed, ref, useId, watch } from "vue";
import SubjectAliasEditor from "~/components/subject/SubjectAliasEditor.vue";
import { ElMessage } from "element-plus";
import { useI18n } from "vue-i18n";
import { useQueryClient } from "@tanstack/vue-query";
import { notifyError } from "~/api/http";
import { subjectKeys } from "~/api/query-keys";
import { updateSubject, type SubjectVO } from "~/api/subject";
import type { InfoListItem } from "~/components/common/InfoList.vue";
import { useSubjectDetail } from "~/composables/useSubjectWorkbench";
import { useLeaveGuard } from "~/composables/useWorkspaceRoute";
import FormFieldRow from "~/components/common/FormFieldRow.vue";
import FormFieldRows from "~/components/common/FormFieldRows.vue";
import { Button } from "~/components/ui/button";
import { Input } from "~/components/ui/input";
import { Textarea } from "~/components/ui/textarea";

defineOptions({ inheritAttrs: false });
const props = defineProps<{ subjectId: string }>();
const emit = defineEmits<{ refresh: [] }>();

const { t } = useI18n();
const aliasEditor = ref<InstanceType<typeof SubjectAliasEditor>>();
const queryClient = useQueryClient();
const detail = useSubjectDetail(() => props.subjectId);
const subject = computed(() => detail.data.value);

const facts = computed<InfoListItem[]>(() => [
  {
    key: "id",
    label: t("subject.subjectId"),
    value: props.subjectId,
    mono: true,
    copyable: true,
  },
  {
    key: "datasource",
    label: t("subject.datasource"),
    value: subject.value?.datasource_name || subject.value?.datasource_id,
  },
  {
    key: "createdBy",
    label: t("common.createdBy"),
    value: subject.value?.created_user_name,
  },
]);

const form = ref({ name: "", description: "", aliases: [] as string[] });
const saving = ref(false);

const differs = (value: SubjectVO) =>
  form.value.name !== value.name ||
  form.value.description.trim() !== (value.description || "") ||
  form.value.aliases.join("\n") !== (value.aliases || []).join("\n");
const isDirty = computed(() => !!subject.value && differs(subject.value));
useLeaveGuard(isDirty);

// A reload after save takes the saved values; other reloads keep unsaved edits.
watch(
  subject,
  (value, previous) => {
    if (value && (!previous || !differs(previous))) {
      form.value = {
        name: value.name,
        description: value.description || "",
        aliases: [...(value.aliases || [])],
      };
    }
  },
  { immediate: true },
);

const nameId = useId();
const nameChecked = ref(false);
const nameError = computed(() =>
  nameChecked.value && !form.value.name.trim()
    ? t("common.required", { name: t("common.name") })
    : undefined,
);

async function save() {
  if (aliasEditor.value?.editing || !isDirty.value || saving.value) return;
  nameChecked.value = true;
  if (nameError.value) {
    document.getElementById(nameId)?.focus();
    return;
  }
  saving.value = true;
  try {
    const saved = {
      name: form.value.name.trim(),
      // An empty string clears the description; undefined would leave the old one in place.
      description: form.value.description.trim(),
      aliases: [...form.value.aliases],
    };
    await updateSubject(props.subjectId, saved);
    // The saved values become the baseline at once, so the form reads as clean while the
    // reload runs, and stays clean if the reload fails.
    queryClient.setQueryData<SubjectVO>(
      subjectKeys.detail(props.subjectId),
      (old) => old && { ...old, ...saved, aliases: [...saved.aliases] },
    );
    form.value = saved;
    ElMessage.success(t("subject.updateSuccess"));
    emit("refresh");
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    saving.value = false;
  }
}

const authVisible = ref(false);
</script>

<template>
  <WorkSurface fill-available density="compact" class="settings-column">
    <PageSection :title="t('subject.subjectInfo')">
      <InfoList :items="facts" />
    </PageSection>

    <PageSection :title="t('subject.nameAliasesDescription')">
      <form class="settings-form" novalidate @submit.prevent="save">
        <fieldset :disabled="saving" class="m-0 min-w-0 border-0 p-0">
          <FormFieldRows>
            <FormFieldRow
              :control-id="nameId"
              :label="t('common.name')"
              required
              :error="nameError"
            >
              <template #default="{ id, describedBy, invalid }">
                <Input
                  :id="id"
                  v-model="form.name"
                  required
                  :placeholder="t('common.placeholder.name')"
                  :aria-describedby="describedBy"
                  :aria-invalid="invalid || undefined"
                />
              </template>
            </FormFieldRow>
            <FormFieldRow :label="t('common.aliases')" group>
              <SubjectAliasEditor ref="aliasEditor" v-model="form.aliases" />
            </FormFieldRow>
            <FormFieldRow :label="t('common.description')">
              <template #default="{ id }">
                <Textarea
                  :id="id"
                  v-model="form.description"
                  :rows="3"
                  :placeholder="t('common.placeholder.description')"
                />
              </template>
            </FormFieldRow>
          </FormFieldRows>
        </fieldset>
        <FormActionBar :dirty="isDirty" :updated-at="subject?.updated_at ?? null">
          <Button type="submit" :disabled="!isDirty || saving" :aria-busy="saving">
            {{ t("common.save") }}
          </Button>
        </FormActionBar>
      </form>
    </PageSection>

    <PageSection :title="t('permission.title')">
      <template #actions>
        <Button type="button" variant="outline" @click="authVisible = true">
          {{ t("permission.button") }}
        </Button>
      </template>
    </PageSection>
  </WorkSurface>

  <AuthDialog v-model:visible="authVisible" resource-type="SUBJECT" :resource-id="subjectId" />
</template>

<style scoped>
.settings-form {
  max-inline-size: 56rem;
}
</style>
