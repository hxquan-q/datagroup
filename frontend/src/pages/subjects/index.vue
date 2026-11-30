<route lang="yaml">
meta:
  activeMenu: /subjects
</route>

<script setup lang="ts">
import { onMounted, ref } from "vue";
import { useLocalStorage } from "@vueuse/core";
import { ElMessage, ElMessageBox } from "element-plus";
import { useI18n } from "vue-i18n";
import { useRouter } from "vue-router";
import type { SubjectVO } from "~/api/subject";
import { deleteSubject, listSubjects } from "~/api/subject";
import { notifyError } from "~/api/http";
import { Plus, RefreshCw as Refresh } from "@lucide/vue";
import AuthDialog from "~/components/common/AuthDialog.vue";
import ListToolbar from "~/components/common/ListToolbar.vue";
import ViewModeToggle from "~/components/common/ViewModeToggle.vue";
import SubjectCardGrid from "~/components/subject/SubjectCardGrid.vue";
import { useListRoute } from "~/composables/useWorkspaceRoute";

const { t } = useI18n();
const router = useRouter();

const loading = ref(false);
const viewMode = useLocalStorage<"table" | "cards">("xiaoai.subjects.view", "table");
const subjectList = ref<SubjectVO[]>([]);
const dialogVisible = ref(false);
const currentSubject = ref<SubjectVO | null>(null);
const listRoute = useListRoute();
const searchKeyword = ref(listRoute.initial.keyword);

const page = ref(listRoute.initial.page);
const pageSize = ref(listRoute.initial.size);
const total = ref(0);

const authDialogVisible = ref(false);
const authResourceId = ref("");

const handleAuthorize = (subject: SubjectVO) => {
  authResourceId.value = subject.id;
  authDialogVisible.value = true;
};

const loadSubjects = async () => {
  try {
    loading.value = true;
    const keyword = searchKeyword.value.trim() || undefined;
    listRoute.sync(keyword ?? "", page.value, pageSize.value);
    const response = await listSubjects(page.value, pageSize.value, keyword);
    subjectList.value = response.data || [];
    total.value = response.total ?? 0;
  } catch (error) {
    console.error("Failed to load subjects:", error);
    notifyError(error, t("common.loadFailed"));
  } finally {
    loading.value = false;
  }
};

const handleSearch = () => {
  page.value = 1;
  loadSubjects();
};

const handleClearSearch = () => {
  searchKeyword.value = "";
  page.value = 1;
  loadSubjects();
};

const handlePageChange = (p: number) => {
  page.value = p;
  loadSubjects();
};

const handlePageSizeChange = (ps: number) => {
  pageSize.value = ps;
  page.value = 1;
  loadSubjects();
};

const handleRefresh = () => {
  loadSubjects();
};

const handleCreate = () => {
  currentSubject.value = null;
  dialogVisible.value = true;
};

const handleEdit = (subject: SubjectVO) => {
  currentSubject.value = { ...subject };
  dialogVisible.value = true;
};

const handleDelete = async (subject: SubjectVO) => {
  try {
    await ElMessageBox.confirm(
      t("common.confirmDelete", { name: subject.name }),
      t("common.warning"),
      {
        confirmButtonText: t("common.confirm"),
        cancelButtonText: t("common.cancel"),
        type: "warning",
      },
    );

    await deleteSubject(subject.id);
    ElMessage.success(t("common.deleteSuccess"));
    await loadSubjects();
  } catch (error) {
    console.error("Failed to delete:", error);
    notifyError(error, t("common.operationFailed"));
  }
};

const handleDetail = (subject: SubjectVO) => {
  router.push(
    listRoute.toDetail(`/subjects/${subject.id}`, searchKeyword.value, page.value, pageSize.value),
  );
};

const handleDialogSuccess = () => {
  dialogVisible.value = false;
  loadSubjects();
};

onMounted(() => {
  loadSubjects();
});
</script>

<template>
  <div class="list-page">
    <div class="page-heading">
      <div>
        <h1>{{ t("subject.title") }}</h1>
        <p>{{ t("subject.subtitle") }}</p>
      </div>
      <div class="heading-actions">
        <ViewModeToggle v-model="viewMode" />
        <el-button :icon="Refresh" :loading="loading" @click="handleRefresh">
          {{ t("common.refresh") }}
        </el-button>
        <el-button type="primary" :icon="Plus" @click="handleCreate">
          {{ t("subject.createButton") }}
        </el-button>
      </div>
    </div>

    <DataTableShell
      :loading="loading"
      :total="total"
      :page="page"
      :page-size="pageSize"
      :frameless="viewMode === 'cards'"
      @page-change="handlePageChange"
      @page-size-change="handlePageSizeChange"
    >
      <template #toolbar>
        <ListToolbar
          v-model="searchKeyword"
          :placeholder="t('subject.searchPlaceholder')"
          @search="handleSearch"
          @clear="handleClearSearch"
        />
      </template>
      <SubjectCardGrid
        v-if="viewMode === 'cards'"
        :subjects="subjectList"
        :has-filter="!!searchKeyword"
        @detail="handleDetail"
      />
      <SubjectTable
        v-else
        :data="subjectList"
        :has-filter="!!searchKeyword"
        @detail="handleDetail"
        @edit="handleEdit"
        @delete="handleDelete"
        @authorize="handleAuthorize"
      />
    </DataTableShell>

    <SubjectDialog
      v-model="dialogVisible"
      :subject="currentSubject"
      @success="handleDialogSuccess"
    />

    <AuthDialog
      v-model:visible="authDialogVisible"
      resource-type="SUBJECT"
      :resource-id="authResourceId"
    />
  </div>
</template>
