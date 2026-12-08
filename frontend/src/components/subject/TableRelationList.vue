<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import { useRoute } from "vue-router";
import { useI18n } from "vue-i18n";
import { useQueryClient } from "@tanstack/vue-query";
import { ElMessage, ElMessageBox } from "element-plus";
import { Plus, RefreshCw as Refresh, WandSparkles } from "@lucide/vue";
import { getSubjectTables, type TableInfoVO } from "~/api/subject";
import type { TableColumnVO } from "~/api/column";
import type {
  TableRelationPayload,
  TableRelationRecommendationVO,
  TableRelationVO,
} from "~/api/table-relation";
import {
  createTableRelation,
  deleteTableRelation,
  listRelationColumns,
  listTableRelationRecommendations,
  listTableRelations,
  updateTableRelation,
} from "~/api/table-relation";
import { notifyError } from "~/api/http";
import { ontologyKeys, relationColumnKeys } from "~/api/query-keys";
import type { StatusTone } from "~/components/common/StatusBadge.vue";
import { formatDateTime } from "~/composables/datetime";
import { tableRelationLabel } from "./conceptGraphLogic";

const props = defineProps<{ subjectId: string; datasourceId: string }>();
const emit = defineEmits<{ refresh: [] }>();
const { t, te } = useI18n();
const route = useRoute();
const queryClient = useQueryClient();
const loading = ref(false);
const saving = ref(false);
const relations = ref<TableRelationVO[]>([]);
const graphRelations = ref<TableRelationVO[]>([]);
const linkedRelation = computed(() =>
  graphRelations.value.find(({ id }) => id === route.query.table_relation),
);
const tables = ref<TableInfoVO[]>([]);
const total = ref(0);
const page = ref(1);
const size = ref(20);
const dialogVisible = ref(false);
const editing = ref<TableRelationVO | null>(null);
const factColumns = ref<TableColumnVO[]>([]);
const dimensionColumns = ref<TableColumnVO[]>([]);
const form = ref<TableRelationPayload>({ cardinality: "MANY_TO_ONE" });
const recommendVisible = ref(false);
const recommending = ref(false);
const confirmingKey = ref("");
const recommendations = ref<TableRelationRecommendationVO[]>([]);
const viewMode = ref<"graph" | "table">("graph");
const selectedRecommendations = ref<TableRelationRecommendationVO[]>([]);
const batchConfirming = ref(false);
const tableOptions = computed(() =>
  tables.value.map((table) => ({ label: table.name, value: table.id })),
);
const cardinalityOptions = ["MANY_TO_ONE", "ONE_TO_ONE", "ONE_TO_MANY", "MANY_TO_MANY"];
const cardinalityLabel = (value: string) =>
  te(`ontology.cardinalities.${value}`) ? t(`ontology.cardinalities.${value}`) : value;
const confidenceLabel = (value?: string) =>
  value && te(`relation.confidenceLevels.${value}`)
    ? t(`relation.confidenceLevels.${value}`)
    : value || "-";

/** Reports a create, update or delete of a table relation to the shared readers. */
function relationsChanged() {
  emit("refresh");
  void queryClient.invalidateQueries({ queryKey: ontologyKeys.joins(props.subjectId) });
}

function refreshAll() {
  void queryClient.invalidateQueries({ queryKey: relationColumnKeys.subject(props.subjectId) });
  loadRelations();
  loadGraphRelations();
  loadRecommendations();
}

async function loadRelations() {
  loading.value = true;
  try {
    const resp = await listTableRelations(props.subjectId, page.value, size.value);
    relations.value = resp.data;
    total.value = resp.total;
  } catch (error) {
    notifyError(error, t("common.loadFailed"));
  } finally {
    loading.value = false;
  }
}

async function loadGraphRelations() {
  try {
    const first = await listTableRelations(props.subjectId, 1, 100);
    const items = [...first.data];
    const pages = Math.ceil((first.total || 0) / 100);
    for (let next = 2; next <= pages; next += 1) {
      items.push(...(await listTableRelations(props.subjectId, next, 100)).data);
    }
    graphRelations.value = items;
  } catch (error) {
    notifyError(error, t("common.loadFailed"));
  }
}

async function loadTables() {
  try {
    const first = await getSubjectTables(props.subjectId, 1, 100);
    const items = [...first.data];
    const pages = Math.ceil((first.total || 0) / 100) - 1;
    for (let next = 2; next <= pages + 1; next += 1) {
      items.push(...(await getSubjectTables(props.subjectId, next, 100)).data);
    }
    tables.value = items;
    if (items.length > 24) viewMode.value = "table";
  } catch (error) {
    notifyError(error, t("common.loadFailed"));
  }
}

async function loadColumnOptions() {
  try {
    if (form.value.fact_table_id)
      factColumns.value = await listRelationColumns(props.subjectId, form.value.fact_table_id);
    if (form.value.dimension_table_id)
      dimensionColumns.value = await listRelationColumns(
        props.subjectId,
        form.value.dimension_table_id,
      );
  } catch (error) {
    notifyError(error, t("common.loadFailed"));
  }
}

function openCreate() {
  editing.value = null;
  form.value = { cardinality: "MANY_TO_ONE" };
  factColumns.value = [];
  dimensionColumns.value = [];
  dialogVisible.value = true;
}

async function openEdit(row: TableRelationVO) {
  editing.value = row;
  form.value = {
    fact_table_id: row.fact_table_id,
    fact_column: row.fact_column,
    dimension_table_id: row.dimension_table_id,
    dimension_column: row.dimension_column,
    cardinality: row.cardinality,
    owner: row.owner,
    description: row.description ?? undefined,
  };
  dialogVisible.value = true;
  await loadColumnOptions();
}

async function tableChanged() {
  if (!editing.value) {
    form.value.fact_column = "";
    form.value.dimension_column = "";
  }
  await loadColumnOptions();
}

async function save() {
  if (
    !form.value.fact_table_id ||
    !form.value.dimension_table_id ||
    !form.value.fact_column ||
    !form.value.dimension_column
  ) {
    ElMessage.warning(t("relation.requiredFields"));
    return;
  }
  saving.value = true;
  try {
    const payload: TableRelationPayload = { ...form.value };
    if (editing.value) {
      delete payload.fact_table_id;
      delete payload.dimension_table_id;
      await updateTableRelation(editing.value.id, payload);
      ElMessage.success(t("relation.updateSuccess"));
    } else {
      await createTableRelation(props.subjectId, payload);
      ElMessage.success(t("relation.createSuccess"));
    }
    dialogVisible.value = false;
    relationsChanged();
    await Promise.all([loadRelations(), loadGraphRelations()]);
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    saving.value = false;
  }
}

function recommendationKey(item: TableRelationRecommendationVO) {
  return `${item.fact_table_id}|${item.fact_column}|${item.dimension_table_id}|${item.dimension_column}`;
}

function confidenceTone(confidence?: string): StatusTone {
  if (confidence === "HIGH") return "success";
  if (confidence === "MEDIUM") return "warning";
  return "neutral";
}

function evidenceLabel(code: string) {
  return t(`relation.evidenceLabels.${code}`);
}

async function loadRecommendations() {
  recommending.value = true;
  try {
    recommendations.value = await listTableRelationRecommendations(props.subjectId, 50);
  } catch (error) {
    notifyError(error, t("common.loadFailed"));
  } finally {
    recommending.value = false;
  }
}

async function openRecommendations() {
  recommendVisible.value = true;
  selectedRecommendations.value = [];
  await loadRecommendations();
}

async function confirmRecommendation(item: TableRelationRecommendationVO) {
  const key = recommendationKey(item);
  confirmingKey.value = key;
  try {
    await createTableRelation(props.subjectId, {
      fact_table_id: item.fact_table_id,
      fact_column: item.fact_column,
      dimension_table_id: item.dimension_table_id,
      dimension_column: item.dimension_column,
      cardinality: item.cardinality || "MANY_TO_ONE",
    });
    recommendations.value = recommendations.value.filter(
      (candidate) => recommendationKey(candidate) !== key,
    );
    ElMessage.success(t("relation.confirmSuccess"));
    relationsChanged();
    await Promise.all([loadRelations(), loadGraphRelations()]);
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    confirmingKey.value = "";
  }
}

async function confirmSelectedRecommendations() {
  if (!selectedRecommendations.value.length) return;
  batchConfirming.value = true;
  const results = await Promise.allSettled(
    selectedRecommendations.value.map((item) =>
      createTableRelation(props.subjectId, {
        fact_table_id: item.fact_table_id,
        fact_column: item.fact_column,
        dimension_table_id: item.dimension_table_id,
        dimension_column: item.dimension_column,
        cardinality: item.cardinality || "MANY_TO_ONE",
      }),
    ),
  );
  const succeeded = new Set<string>();
  results.forEach((result, index) => {
    if (result.status === "fulfilled")
      succeeded.add(recommendationKey(selectedRecommendations.value[index]));
  });
  recommendations.value = recommendations.value.filter(
    (item) => !succeeded.has(recommendationKey(item)),
  );
  selectedRecommendations.value = [];
  batchConfirming.value = false;
  if (succeeded.size) {
    ElMessage.success(t("relation.batchConfirmSuccess", { count: succeeded.size }));
    relationsChanged();
    await Promise.all([loadRelations(), loadGraphRelations()]);
  }
  const failed = results.length - succeeded.size;
  if (failed) ElMessage.warning(t("relation.batchConfirmPartial", { count: failed }));
}

async function confirmGraphBatch(items: TableRelationRecommendationVO[]) {
  selectedRecommendations.value = items;
  await confirmSelectedRecommendations();
}

async function remove(row: TableRelationVO) {
  try {
    await ElMessageBox.confirm(t("relation.deleteConfirm"), t("common.warning"), {
      type: "warning",
    });
    await deleteTableRelation(row.id);
    ElMessage.success(t("relation.deleteSuccess"));
    relationsChanged();
    await Promise.all([loadRelations(), loadGraphRelations()]);
  } catch (error) {
    if (error !== "cancel") notifyError(error, t("common.operationFailed"));
  }
}

onMounted(() => {
  loadTables();
  loadRelations();
  loadGraphRelations();
  loadRecommendations();
});
</script>

<template>
  <PageSection :title="t('relation.title')" :description="t('relation.subtitle')">
    <template #actions>
      <el-button :icon="Refresh" @click="refreshAll">{{ t("common.refresh") }}</el-button>
      <el-button :icon="WandSparkles" @click="openRecommendations">{{
        t("relation.recommendButton")
      }}</el-button>
      <el-button :icon="Plus" @click="openCreate">{{ t("relation.createButton") }}</el-button>
    </template>

    <div class="flex flex-col gap-4">
      <div
        v-if="linkedRelation"
        class="rounded-control border border-[var(--stroke-default)] px-4 py-3"
        role="status"
      >
        <strong>{{ t("ontology.physicalRelation") }}</strong>
        <p class="mt-1 break-all font-mono text-xs text-[var(--ink-secondary)]">
          {{ tableRelationLabel(linkedRelation) }}
        </p>
      </div>

      <el-radio-group v-model="viewMode" class="self-start" :aria-label="t('relation.title')">
        <el-radio-button value="graph">{{ t("relation.graphView") }}</el-radio-button>
        <el-radio-button value="table">{{ t("relation.tableView") }}</el-radio-button>
      </el-radio-group>

      <TableRelationGraph
        v-if="viewMode === 'graph'"
        :subject-id="subjectId"
        :tables="tables"
        :relations="graphRelations"
        :recommendations="recommendations"
        :loading="loading"
        @confirm="confirmRecommendation"
        @batch-confirm="confirmGraphBatch"
      />

      <DataTableShell
        v-show="viewMode === 'table'"
        :loading="loading"
        :total="total"
        :page="page"
        :page-size="size"
        :page-sizes="[size]"
        @page-change="
          page = $event;
          loadRelations();
        "
      >
        <el-table :data="relations" class="console-responsive-table console-list-table w-full">
          <!-- @vue-generic {TableRelationVO} -->
          <el-table-column :label="t('relation.factTable')" min-width="170">
            <template #default="{ row }">
              <ListIdentityCell
                :label="row.fact_table_name || row.fact_table_id"
                :identifier="row.fact_column"
                :to="{
                  path: `/datasources/${props.datasourceId}/tables`,
                  query: { table: row.fact_table_id },
                }"
              />
            </template>
          </el-table-column>
          <!-- @vue-generic {TableRelationVO} -->
          <el-table-column :label="t('relation.dimensionTable')" min-width="170">
            <template #default="{ row }">
              <ListIdentityCell
                :label="row.dimension_table_name || row.dimension_table_id"
                :identifier="row.dimension_column"
                :to="{
                  path: `/datasources/${props.datasourceId}/tables`,
                  query: { table: row.dimension_table_id },
                }"
              />
            </template>
          </el-table-column>
          <el-table-column
            prop="cardinality"
            :label="t('relation.cardinality')"
            width="120"
            align="center"
          >
            <template #default="{ row }">
              <StatusBadge>{{ cardinalityLabel(row.cardinality) }}</StatusBadge>
            </template>
          </el-table-column>
          <el-table-column prop="owner" :label="t('relation.owner')" width="88" />
          <el-table-column :label="t('metric.revision')" width="70" align="center">
            <template #default="{ row }">v{{ row.revision || 1 }}</template>
          </el-table-column>
          <el-table-column :label="t('common.updatedAt')" width="155">
            <template #default="{ row }">
              <ListCellText :value="row.updated_at ? formatDateTime(row.updated_at) : '-'" />
            </template>
          </el-table-column>
          <!-- @vue-generic {TableRelationVO} -->
          <el-table-column
            class-name="console-action-column"
            fixed="right"
            :label="t('common.actions')"
            width="104"
            align="right"
          >
            <template #default="{ row }">
              <div class="table-actions !gap-1.5">
                <el-button type="primary" link class="!px-0" @click="openEdit(row)">{{
                  t("common.edit")
                }}</el-button>
                <el-button type="danger" link class="!ml-0 !px-0" @click="remove(row)">{{
                  t("common.delete")
                }}</el-button>
              </div>
            </template>
          </el-table-column>
          <template #empty
            ><el-empty :description="t('relation.emptyList')" :image-size="88"
          /></template>
        </el-table>
      </DataTableShell>

      <el-dialog
        v-model="recommendVisible"
        :title="t('relation.recommendTitle')"
        width="min(1080px, calc(100vw - 32px))"
        destroy-on-close
      >
        <div class="mb-3 flex flex-col gap-3 md:flex-row md:items-center md:justify-between">
          <div class="text-xs leading-5 text-[var(--ep-text-color-secondary)]">
            {{ t("relation.recommendSubtitle") }}
          </div>
          <el-button
            type="primary"
            size="small"
            :disabled="!selectedRecommendations.length"
            :loading="batchConfirming"
            @click="confirmSelectedRecommendations"
          >
            {{ t("relation.batchConfirm", { count: selectedRecommendations.length }) }}
          </el-button>
        </div>
        <el-table
          v-loading="recommending"
          :data="recommendations"
          max-height="520"
          class="console-responsive-table w-full"
          @selection-change="selectedRecommendations = $event"
        >
          <el-table-column type="selection" width="42" />
          <el-table-column :label="t('relation.factTable')" min-width="190">
            <template #default="{ row }">
              <div class="font-medium">{{ row.fact_table_name || row.fact_table_id }}</div>
              <div class="font-mono text-xs text-[var(--ep-text-color-secondary)]">
                {{ row.fact_column }}
              </div>
            </template>
          </el-table-column>
          <el-table-column :label="t('relation.dimensionTable')" min-width="170">
            <template #default="{ row }">
              <div class="font-medium">
                {{ row.dimension_table_name || row.dimension_table_id }}
              </div>
              <div class="font-mono text-xs text-[var(--ep-text-color-secondary)]">
                {{ row.dimension_column }}
              </div>
            </template>
          </el-table-column>
          <el-table-column :label="t('relation.source')" width="95" align="center">
            <template #default="{ row }">
              <StatusBadge :tone="row.source === 'FOREIGN_KEY' ? 'success' : 'neutral'">{{
                row.source === "FOREIGN_KEY"
                  ? t("relation.sourcePhysical")
                  : t("relation.sourceInferred")
              }}</StatusBadge>
            </template>
          </el-table-column>
          <el-table-column :label="t('relation.confidence')" width="85" align="center">
            <template #default="{ row }">
              <StatusBadge :tone="confidenceTone(row.confidence)">{{
                confidenceLabel(row.confidence)
              }}</StatusBadge>
            </template>
          </el-table-column>
          <el-table-column :label="t('relation.score')" width="70" align="center">
            <template #default="{ row }">{{ row.score ?? "-" }}</template>
          </el-table-column>
          <el-table-column :label="t('relation.evidence')" min-width="150">
            <template #default="{ row }">
              <div class="flex flex-wrap gap-1">
                <StatusBadge v-for="code in row.evidence || []" :key="code">{{
                  evidenceLabel(code)
                }}</StatusBadge>
              </div>
            </template>
          </el-table-column>
          <el-table-column :label="t('relation.cardinality')" width="145">
            <template #default="{ row }">
              <el-select v-model="row.cardinality" size="small" class="w-full">
                <el-option
                  v-for="item in cardinalityOptions"
                  :key="item"
                  :label="cardinalityLabel(item)"
                  :value="item"
                />
              </el-select>
            </template>
          </el-table-column>
          <!-- @vue-generic {TableRelationRecommendationVO} -->
          <el-table-column
            class-name="console-action-column"
            fixed="right"
            :label="t('common.actions')"
            width="96"
            align="center"
          >
            <template #default="{ row }">
              <el-button
                type="primary"
                link
                :loading="confirmingKey === recommendationKey(row)"
                @click="confirmRecommendation(row)"
                >{{ t("relation.confirm") }}</el-button
              >
            </template>
          </el-table-column>
          <template #empty
            ><el-empty :description="t('relation.emptyRecommendations')" :image-size="88"
          /></template>
        </el-table>
      </el-dialog>

      <el-dialog
        v-model="dialogVisible"
        :title="editing ? t('relation.editTitle') : t('relation.createTitle')"
        width="min(640px, calc(100vw - 32px))"
        destroy-on-close
      >
        <el-form label-position="top">
          <div class="grid grid-cols-1 gap-4 md:grid-cols-2">
            <el-form-item :label="t('relation.factTable')" required>
              <el-select
                v-model="form.fact_table_id"
                :disabled="Boolean(editing)"
                filterable
                class="w-full"
                @change="tableChanged"
              >
                <el-option
                  v-for="item in tableOptions"
                  :key="item.value"
                  :label="item.label"
                  :value="item.value"
                />
              </el-select>
            </el-form-item>
            <el-form-item :label="t('relation.dimensionTable')" required>
              <el-select
                v-model="form.dimension_table_id"
                :disabled="Boolean(editing)"
                filterable
                class="w-full"
                @change="tableChanged"
              >
                <el-option
                  v-for="item in tableOptions"
                  :key="item.value"
                  :label="item.label"
                  :value="item.value"
                />
              </el-select>
            </el-form-item>
            <el-form-item :label="t('relation.factColumn')" required>
              <el-select
                v-model="form.fact_column"
                filterable
                allow-create
                default-first-option
                class="w-full"
              >
                <el-option
                  v-for="col in factColumns"
                  :key="col.id || col.name"
                  :label="col.name"
                  :value="col.name"
                />
              </el-select>
            </el-form-item>
            <el-form-item :label="t('relation.dimensionColumn')" required>
              <el-select
                v-model="form.dimension_column"
                filterable
                allow-create
                default-first-option
                class="w-full"
              >
                <el-option
                  v-for="col in dimensionColumns"
                  :key="col.id || col.name"
                  :label="col.name"
                  :value="col.name"
                />
              </el-select>
            </el-form-item>
            <el-form-item :label="t('relation.cardinality')">
              <el-select v-model="form.cardinality" class="w-full">
                <el-option
                  v-for="item in cardinalityOptions"
                  :key="item"
                  :label="cardinalityLabel(item)"
                  :value="item"
                />
              </el-select>
            </el-form-item>
            <el-form-item :label="t('relation.owner')"
              ><el-input v-model="form.owner"
            /></el-form-item>
          </div>
          <el-form-item :label="t('common.description')"
            ><el-input v-model="form.description" type="textarea" :rows="2"
          /></el-form-item>
        </el-form>
        <template #footer>
          <el-button @click="dialogVisible = false">{{ t("common.cancel") }}</el-button>
          <el-button type="primary" :loading="saving" @click="save">{{
            t("common.save")
          }}</el-button>
        </template>
      </el-dialog>
    </div>
  </PageSection>
</template>
