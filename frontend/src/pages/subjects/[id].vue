<route lang="yaml">
meta:
  activeMenu: /subjects
</route>

<script setup lang="ts">
import { computed, nextTick, ref, watch } from "vue";
import { useEventBus } from "@vueuse/core";
import { useRoute } from "vue-router";
import { ElMessage } from "element-plus";
import { useI18n } from "vue-i18n";
import type { SubjectVO, UpdateSubjectRequest } from "~/api/subject";
import { getSubject, updateSubject } from "~/api/subject";
import { notifyError } from "~/api/http";
import AuthDialog from "~/components/common/AuthDialog.vue";
import type { InfoListItem } from "~/components/common/InfoList.vue";
import SubjectObjectTree from "~/components/subject/SubjectObjectTree.vue";
import SubjectPublishBar from "~/components/subject/SubjectPublishBar.vue";
import { useSubjectWorkbench } from "~/composables/useSubjectWorkbench";
import { assistantWorkspaceChange } from "~/composables/useAssistantDock";
import { useDetailTabs, workspaceListLocation } from "~/composables/useWorkspaceRoute";
import { useRecordVisit } from "~/composables/useRecentVisits";

const { t } = useI18n();
const route = useRoute("/subjects/[id]");

const subjectId = computed(() => route.params.id as string);

const loading = ref(false);
const saving = ref(false);
const authDialogVisible = ref(false);
const subject = ref<SubjectVO | null>(null);
useRecordVisit("subject", subjectId, () => subject.value?.name);

const formData = ref<UpdateSubjectRequest>({});
const newAlias = ref("");
const newAliasInputVisible = ref(false);
const newAliasInputRef = ref();

const breadcrumbs = computed(() => [
  { label: t("subject.title"), to: workspaceListLocation("/subjects", route.query) },
  { label: subject.value?.name || subjectId.value },
]);

const {
  counts,
  validation,
  publishing,
  loading: summaryLoading,
  incomplete,
  refresh,
  applyValidationRun,
} = useSubjectWorkbench(subjectId);
useEventBus(assistantWorkspaceChange).on(refresh);

const nodes = computed(() => [
  { key: "basic", label: t("subject.basicInfo") },
  { key: "tables", label: t("subject.tableManagement"), count: counts.value.tables },
  { key: "terms", label: t("subject.termManagement"), count: counts.value.terms },
  { key: "concepts", label: t("ontology.title") },
  { key: "metrics", label: t("metric.title"), count: counts.value.metrics },
  { key: "relations", label: t("relation.title"), count: counts.value.relations },
  { key: "validation", label: t("subject.validationTab"), count: counts.value.validation },
  { key: "dictionary", label: t("assistant.dictionary") },
]);

const subjectFacts = computed<InfoListItem[]>(() => [
  {
    key: "id",
    label: t("subject.subjectId"),
    value: subject.value?.id,
    mono: true,
    copyable: true,
  },
]);

const isDirty = computed(() => {
  if (!subject.value) return false;
  const s = subject.value;
  return (
    formData.value.name !== s.name ||
    (formData.value.description ?? "") !== (s.description ?? "") ||
    JSON.stringify(formData.value.aliases ?? []) !== JSON.stringify(s.aliases ?? [])
  );
});

function resetForm(s: SubjectVO) {
  formData.value = {
    name: s.name,
    description: s.description || undefined,
    aliases: [...(s.aliases || [])],
  };
  newAliasInputVisible.value = false;
  newAlias.value = "";
}

const activeTab = useDetailTabs("/subjects", {
  dirty: isDirty,
  discard: () => {
    if (subject.value) resetForm(subject.value);
  },
});

let subjectRequest = 0;
const loadSubject = async () => {
  const request = ++subjectRequest;
  try {
    loading.value = true;
    const s = await getSubject(subjectId.value);
    if (request !== subjectRequest) return;
    subject.value = s;
    resetForm(s);
  } catch (error) {
    if (request !== subjectRequest) return;
    console.error("Failed to load subject:", error);
    notifyError(error, t("common.loadFailed"));
  } finally {
    if (request === subjectRequest) loading.value = false;
  }
};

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

const removeAlias = (alias: string) => {
  formData.value.aliases = formData.value.aliases?.filter((a) => a !== alias) || [];
};

const handleSave = async () => {
  try {
    saving.value = true;
    await updateSubject(subjectId.value, formData.value);
    ElMessage.success(t("subject.updateSuccess"));
    await loadSubject();
    refresh();
  } catch (error) {
    console.error("Failed to update subject:", error);
    notifyError(error, t("common.operationFailed"));
  } finally {
    saving.value = false;
  }
};

watch(
  subjectId,
  () => {
    subject.value = null;
    formData.value = {};
    newAlias.value = "";
    newAliasInputVisible.value = false;
    authDialogVisible.value = false;
    void loadSubject();
  },
  { immediate: true },
);
</script>

<template>
  <div class="subject-detail-page">
    <DetailPageShell
      v-loading="loading"
      class="workbench-heading"
      :breadcrumbs="breadcrumbs"
      :title="subject?.name || subjectId"
      :description="subject?.description || undefined"
    >
      <template #meta>
        <span
          >{{ t("subject.datasource") }}:
          {{ subject?.datasource_name || subject?.datasource_id || "-" }}</span
        >
      </template>
      <template #actions>
        <el-button @click="authDialogVisible = true">
          {{ t("permission.button") }}
        </el-button>
      </template>
    </DetailPageShell>

    <SubjectPublishBar
      :subject-id="subjectId"
      :publishing="publishing"
      :validation="validation"
      :loading="summaryLoading"
      :incomplete="incomplete"
      :updated-at="subject?.updated_at"
      @refresh="refresh"
      @regression="applyValidationRun"
    />

    <div class="workbench-body">
      <SubjectObjectTree :nodes="nodes" :active="activeTab" @navigate="activeTab = $event" />
      <div class="detail-page-content workbench-content">
        <div v-if="activeTab === 'basic'" class="max-w-3xl">
          <PageSection :title="t('subject.subjectInfo')">
            <InfoList :items="subjectFacts" />
          </PageSection>
          <PageSection :title="t('subject.nameAliasesDescription')">
            <el-form label-position="top" class="flex flex-col gap-4">
              <el-form-item :label="t('common.name')" required class="!mb-0">
                <el-input v-model="formData.name" :placeholder="t('common.placeholder.name')" />
              </el-form-item>

              <el-form-item :label="t('common.aliases')" class="!mb-0">
                <div class="flex flex-wrap items-center gap-2">
                  <el-tag
                    v-for="alias in formData.aliases"
                    :key="alias"
                    class="semantic-alias-tag"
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
                    class="w-28"
                    size="small"
                    @keyup.enter="handleNewAliasConfirm"
                    @blur="handleNewAliasConfirm"
                  />
                  <el-button v-else size="small" class="!px-2.5" @click="showNewAliasInput">
                    + {{ t("common.addAlias") }}
                  </el-button>
                </div>
              </el-form-item>

              <el-form-item :label="t('common.description')" class="!mb-0">
                <el-input
                  v-model="formData.description"
                  type="textarea"
                  :rows="3"
                  :placeholder="t('common.placeholder.description')"
                />
              </el-form-item>
            </el-form>
            <FormActionBar :dirty="isDirty">
              <el-button
                type="primary"
                plain
                :loading="saving"
                :disabled="!isDirty"
                @click="handleSave"
              >
                {{ t("common.save") }}
              </el-button>
            </FormActionBar>
          </PageSection>
        </div>

        <div v-else class="scope-panel">
          <RouterView v-slot="{ Component }">
            <component
              :is="Component"
              :subject-id="subjectId"
              :datasource-id="subject?.datasource_id"
              @refresh="refresh"
            />
          </RouterView>
        </div>
      </div>
    </div>

    <AuthDialog
      v-model:visible="authDialogVisible"
      resource-type="SUBJECT"
      :resource-id="subjectId"
    />
  </div>
</template>

<style scoped>
.subject-detail-page {
  display: flex;
  width: 100%;
  min-height: 100%;
  flex-direction: column;
}

.workbench-heading {
  padding: 12px 16px;
}

.workbench-body {
  display: flex;
  flex: 1;
}

.workbench-content {
  flex: 1;
  min-width: 0;
  padding: 12px 16px;
}

@media (width < 768px) {
  .workbench-body {
    flex-direction: column;
  }

  .workbench-heading,
  .workbench-content {
    padding-inline: 12px;
  }
}
</style>
