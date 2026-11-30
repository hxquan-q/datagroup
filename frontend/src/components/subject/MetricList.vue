<script setup lang="ts">
import { onMounted, ref } from "vue";
import { useI18n } from "vue-i18n";
import { useRoute } from "vue-router";
import { useEventBus } from "@vueuse/core";
import { ElMessage, ElMessageBox } from "element-plus";
import { Plus, Search } from "@lucide/vue";
import type { MetricJoinPlan, MetricVO } from "~/api/metric";
import { deleteMetric, getMetricJoinPlan, listMetrics } from "~/api/metric";
import { notifyError } from "~/api/http";
import { formatDateTime } from "~/composables/datetime";
import { useTableDensity } from "~/composables/responsiveTable";
import { assistantWorkspaceChange } from "~/composables/useAssistantDock";
import MetricJoinDiagnostics from "./MetricJoinDiagnostics.vue";
import DbtImportDialog from "./DbtImportDialog.vue";

const props = defineProps<{ subjectId: string }>();
const emit = defineEmits<{ refresh: [] }>();
const { t } = useI18n();
const route = useRoute();
const { compactActions, compactColumns } = useTableDensity();

const loading = ref(false);
const metrics = ref<MetricVO[]>([]);
const total = ref(0);
const page = ref(1);
const size = ref(20);
const keyword = ref("");
const wizardVisible = ref(false);
const dbtImportVisible = ref(false);
const editingMetric = ref<MetricVO | null>(null);
const joinPlan = ref<MetricJoinPlan | null>(null);
const joinMetric = ref<MetricVO | null>(null);
const joinVisible = ref(false);
const joinLoading = ref(false);
let joinRequest = 0;

async function loadMetrics() {
  loading.value = true;
  try {
    const resp = await listMetrics(
      props.subjectId,
      page.value,
      size.value,
      keyword.value || undefined,
    );
    metrics.value = resp.data;
    total.value = resp.total;
  } catch (error) {
    notifyError(error, t("common.loadFailed"));
  } finally {
    loading.value = false;
  }
}

function openCreate() {
  editingMetric.value = null;
  wizardVisible.value = true;
}

function openEdit(metric: MetricVO) {
  editingMetric.value = metric;
  wizardVisible.value = true;
}

async function openJoinPlan(metric: MetricVO) {
  const request = ++joinRequest;
  joinMetric.value = metric;
  joinPlan.value = null;
  joinVisible.value = true;
  joinLoading.value = true;
  try {
    const result = await getMetricJoinPlan(metric.id);
    if (request === joinRequest) joinPlan.value = result;
  } catch (error) {
    if (request === joinRequest && joinVisible.value) {
      notifyError(error, t("common.loadFailed"));
      joinVisible.value = false;
    }
  } finally {
    if (request === joinRequest) joinLoading.value = false;
  }
}

async function removeMetric(metric: MetricVO) {
  try {
    await ElMessageBox.confirm(
      t("metric.deleteConfirm", { name: metric.name }),
      t("common.warning"),
      {
        type: "warning",
        confirmButtonText: t("common.confirm"),
        cancelButtonText: t("common.cancel"),
      },
    );
    await deleteMetric(metric.id);
    ElMessage.success(t("metric.deleteSuccess"));
    emit("refresh");
    await loadMetrics();
  } catch (error) {
    if (error !== "cancel") notifyError(error, t("common.operationFailed"));
  }
}

function handleSaved() {
  emit("refresh");
  loadMetrics();
}

onMounted(loadMetrics);
useEventBus(assistantWorkspaceChange).on(loadMetrics);
</script>

<template>
  <div class="metric-list flex flex-col gap-4">
    <DataTableShell
      compact
      :loading="loading"
      :total="total"
      :page="page"
      :page-size="size"
      :page-sizes="[10, 20, 50]"
      @page-change="
        page = $event;
        loadMetrics();
      "
      @page-size-change="
        size = $event;
        page = 1;
        loadMetrics();
      "
    >
      <template #toolbar>
        <el-input
          v-model="keyword"
          :placeholder="t('metric.searchPlaceholder')"
          clearable
          class="toolbar-search"
          :prefix-icon="Search"
          @keyup.enter="
            page = 1;
            loadMetrics();
          "
          @clear="
            page = 1;
            loadMetrics();
          "
        />
      </template>
      <template #toolbarActions>
        <el-button @click="dbtImportVisible = true">{{ t("dbtImport.title") }}</el-button>
        <el-button :icon="Plus" @click="openCreate">{{ t("metric.createButton") }}</el-button>
      </template>
      <el-table :data="metrics" class="console-responsive-table console-list-table w-full">
        <el-table-column prop="code" :label="t('metric.code')" min-width="115">
          <template #default="{ row }">
            <ListCellText :value="row.code" mono />
          </template>
        </el-table-column>
        <el-table-column prop="name" :label="t('common.name')" min-width="120">
          <template #default="{ row }">
            <RouterLink
              :to="{ path: route.path, query: { ...route.query, metric: row.id } }"
              :aria-current="route.query.metric === row.id ? 'true' : undefined"
              class="text-[var(--brand-primary)] hover:underline aria-[current=true]:font-semibold"
            >
              <ListCellText :value="row.name" />
            </RouterLink>
          </template>
        </el-table-column>
        <el-table-column
          v-if="!compactColumns"
          prop="owner"
          :label="t('metric.owner')"
          min-width="72"
        >
          <template #default="{ row }"><ListCellText :value="row.owner || '-'" /></template>
        </el-table-column>
        <el-table-column
          v-if="!compactColumns"
          prop="grain"
          :label="t('metric.grain')"
          min-width="80"
        >
          <template #default="{ row }"><ListCellText :value="row.grain || '-'" /></template>
        </el-table-column>
        <el-table-column
          v-if="!compactColumns"
          :label="t('metric.allowedDimensions')"
          min-width="84"
        >
          <template #default="{ row }"
            ><ListCellText :value="row.allowed_dimensions?.join(', ') || '-'"
          /></template>
        </el-table-column>
        <el-table-column :label="t('metric.revision')" width="84" align="center">
          <template #default="{ row }">v{{ row.revision || 1 }}</template>
        </el-table-column>
        <el-table-column :label="t('common.updatedAt')" width="170">
          <template #default="{ row }">
            <ListCellText :value="row.updated_at ? formatDateTime(row.updated_at) : '-'" />
          </template>
        </el-table-column>
        <!-- @vue-generic {MetricVO} -->
        <el-table-column
          class-name="console-action-column"
          :fixed="compactActions ? 'right' : false"
          :label="t('common.actions')"
          :width="compactActions ? 76 : 184"
          align="right"
        >
          <template #default="{ row }">
            <ListRowActions
              :actions="[
                { label: t('metric.joinPlan'), run: () => openJoinPlan(row), inline: true },
                { label: t('common.edit'), run: () => openEdit(row), inline: true },
                { label: t('common.delete'), run: () => removeMetric(row), danger: true },
              ]"
            />
          </template>
        </el-table-column>
        <template #empty>
          <el-empty :description="t('metric.emptyList')" :image-size="88" />
        </template>
      </el-table>
    </DataTableShell>

    <MetricWizard
      v-model:visible="wizardVisible"
      :subject-id="subjectId"
      :metric="editingMetric"
      @saved="handleSaved"
    />
    <DbtImportDialog
      v-model:visible="dbtImportVisible"
      :subject-id="subjectId"
      @applied="handleSaved"
    />
    <el-dialog
      v-model="joinVisible"
      :title="t('metric.joinPlanFor', { name: joinMetric?.name || '' })"
      width="min(640px, calc(100vw - 32px))"
    >
      <div v-loading="joinLoading" class="min-h-16">
        <MetricJoinDiagnostics v-if="joinPlan" :plan="joinPlan" />
      </div>
    </el-dialog>
  </div>
</template>
