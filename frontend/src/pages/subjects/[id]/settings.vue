<script setup lang="ts">
import { computed, nextTick, ref, watch } from "vue";
import { ElMessage } from "element-plus";
import { useI18n } from "vue-i18n";
import { useQueryClient } from "@tanstack/vue-query";
import { notifyError } from "~/api/http";
import { subjectKeys } from "~/api/query-keys";
import { updateSubject, type SubjectVO } from "~/api/subject";
import type { InfoListItem } from "~/components/common/InfoList.vue";
import { useSubjectDetail } from "~/composables/useSubjectWorkbench";
import { useLeaveGuard } from "~/composables/useWorkspaceRoute";

defineOptions({ inheritAttrs: false });
const props = defineProps<{ subjectId: string }>();
const emit = defineEmits<{ refresh: [] }>();

const { t } = useI18n();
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

const aliasInput = ref("");
const aliasEditing = ref(false);
const aliasInputRef = ref<{ focus: () => void }>();

async function startAlias() {
  aliasEditing.value = true;
  await nextTick();
  aliasInputRef.value?.focus();
}

function confirmAlias() {
  const value = aliasInput.value.trim();
  if (value && !form.value.aliases.includes(value)) form.value.aliases.push(value);
  aliasInput.value = "";
  aliasEditing.value = false;
}

function removeAlias(alias: string) {
  form.value.aliases = form.value.aliases.filter((item) => item !== alias);
}

async function save() {
  if (!form.value.name.trim()) {
    ElMessage.warning(t("common.required", { name: t("common.name") }));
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
  <div class="settings-column">
    <section class="work-surface" aria-labelledby="subject-facts">
      <div class="surface-header">
        <h2 id="subject-facts">{{ t("subject.subjectInfo") }}</h2>
      </div>
      <InfoList :items="facts" />
    </section>

    <section class="work-surface" aria-labelledby="subject-form">
      <div class="surface-header">
        <h2 id="subject-form">{{ t("subject.nameAliasesDescription") }}</h2>
      </div>
      <el-form label-position="top" class="flex flex-col gap-4" @submit.prevent>
        <el-form-item :label="t('common.name')" required class="!mb-0">
          <el-input v-model="form.name" :placeholder="t('common.placeholder.name')" />
        </el-form-item>
        <el-form-item :label="t('common.aliases')" class="!mb-0">
          <div class="flex flex-wrap items-center gap-2">
            <el-tag
              v-for="alias in form.aliases"
              :key="alias"
              type="info"
              class="semantic-alias-tag"
              closable
              @close="removeAlias(alias)"
            >
              {{ alias }}
            </el-tag>
            <el-input
              v-if="aliasEditing"
              ref="aliasInputRef"
              v-model="aliasInput"
              class="w-28"
              size="small"
              @keyup.enter="confirmAlias"
              @blur="confirmAlias"
            />
            <el-button v-else size="small" round @click="startAlias">
              + {{ t("common.addAlias") }}
            </el-button>
          </div>
        </el-form-item>
        <el-form-item :label="t('common.description')" class="!mb-0">
          <el-input
            v-model="form.description"
            type="textarea"
            :rows="4"
            :placeholder="t('common.placeholder.description')"
          />
        </el-form-item>
      </el-form>
      <FormActionBar :dirty="isDirty" :updated-at="subject?.updated_at ?? null">
        <el-button type="primary" plain round :loading="saving" :disabled="!isDirty" @click="save">
          {{ t("common.save") }}
        </el-button>
      </FormActionBar>
    </section>

    <section class="work-surface" aria-labelledby="subject-access">
      <div class="surface-header">
        <div>
          <h2 id="subject-access">{{ t("permission.title") }}</h2>
          <p>{{ t("subjectWorkspace.settings.accessSubtitle") }}</p>
        </div>
        <el-button round @click="authVisible = true">{{ t("permission.button") }}</el-button>
      </div>
    </section>

    <AuthDialog v-model:visible="authVisible" resource-type="SUBJECT" :resource-id="subjectId" />
  </div>
</template>

<style scoped>
.settings-column {
  display: flex;
  max-width: 760px;
  flex-direction: column;
  gap: 24px;
}
</style>
