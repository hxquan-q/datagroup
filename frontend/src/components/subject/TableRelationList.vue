<script setup lang="ts">
import { computed, defineAsyncComponent, onScopeDispose, ref, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import { useI18n } from "vue-i18n";
import { useQuery, useQueryClient } from "@tanstack/vue-query";
import { ElMessage } from "element-plus";
import { confirm } from "~/composables/confirm";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogHeader,
  DialogTitle,
} from "~/components/ui/dialog";
import { Empty, EmptyDescription, EmptyHeader } from "~/components/ui/empty";
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "~/components/ui/select";
import { LoaderCircle, Plus, RefreshCw, WandSparkles } from "@lucide/vue";
import { getSubjectTables } from "~/api/subject";
import { useElementSize, useMediaQuery } from "@vueuse/core";
import type { TableRelationRecommendationVO, TableRelationVO } from "~/api/table-relation";
import {
  createTableRelation,
  deleteTableRelation,
  listTableRelationRecommendations,
  listTableRelations,
} from "~/api/table-relation";
import { allPages, notifyError } from "~/api/http";
import { ontologyKeys, relationColumnKeys } from "~/api/query-keys";
import type { StatusTone } from "~/components/common/StatusBadge.vue";
import { formatDateTime } from "~/composables/datetime";
import { Button } from "~/components/ui/button";
import CollectionFeedback from "~/components/common/CollectionFeedback.vue";
import SegmentedTabs from "~/components/common/SegmentedTabs.vue";
import { maxCatalogPage, readCatalogPagination } from "~/utils/catalog-query";
import TableRelationEditor from "./TableRelationEditor.vue";
import { REL_CARDINALITIES } from "./relation-editor-state";
import { tableRelationLabel } from "./conceptGraphLogic";
import { relationColumnRoute } from "./relationTableRoute";
import { qualifiedTableNameById } from "~/utils/table-name";
import { useAuthStore } from "~/stores/auth";

const TableRelationGraph = defineAsyncComponent(() => import("./TableRelationGraph.vue"));

const props = defineProps<{ subjectId: string; datasourceId: string }>();
const emit = defineEmits<{ refresh: [] }>();
const { t, te } = useI18n();
const auth = useAuthStore();
const editable = computed(() => auth.isAdmin);
const route = useRoute();
const router = useRouter();
const queryClient = useQueryClient();
const container = ref<HTMLElement>();
const { width } = useElementSize(container);
const mobile = useMediaQuery("(width < 768px)");
const tablesResource = useQuery({
  queryKey: computed(() => [...ontologyKeys.tables(props.subjectId), "relation-picker"] as const),
  queryFn: ({ queryKey: [, subjectId], signal }) =>
    allPages((page) => getSubjectTables(subjectId, page, 100, undefined, signal)),
  meta: { inlineError: true },
});
const tables = computed(() => tablesResource.data.value ?? []);
const viewMode = computed({
  get: () => {
    const view = route.query.relation_view;
    return view === "graph" || view === "table"
      ? view
      : mobile.value || tables.value.length > 24
        ? "table"
        : "graph";
  },
  set: (view: string) => {
    if (view === "graph" || view === "table")
      void router.replace({ query: { ...route.query, relation_view: view } });
  },
});
const tabs = computed(() => [
  { key: "graph", label: t("relation.graphView") },
  { key: "table", label: t("relation.tableView") },
]);
const page = computed(
  () => readCatalogPagination({ page: route.query.relation_page ?? null }).page,
);
const size = 20;
const list = useQuery({
  queryKey: computed(() => [...ontologyKeys.joins(props.subjectId), "paged", page.value] as const),
  queryFn: ({ signal, queryKey: [, subjectId, , , next] }) =>
    listTableRelations(subjectId, next, size, signal),
  enabled: computed(() => viewMode.value === "table"),
  meta: { inlineError: true },
});
const graph = useQuery({
  queryKey: computed(() => [...ontologyKeys.joins(props.subjectId), "graph"] as const),
  queryFn: ({ signal, queryKey: [, subjectId] }) =>
    allPages((next) => listTableRelations(subjectId, next, 100, signal)),
  enabled: computed(
    () => viewMode.value === "graph" || typeof route.query.table_relation === "string",
  ),
  meta: { inlineError: true },
});
const relations = computed(() => list.data.value?.data ?? []);
const total = computed(() => list.data.value?.total ?? 0);
const graphRelations = computed(() => graph.data.value ?? []);
const linkedRelation = computed(() =>
  graphRelations.value.find(({ id }) => id === route.query.table_relation),
);
const dialogVisible = ref(false);
const editing = ref<TableRelationVO | null>(null);
const recommendVisible = ref(false);
let opener: HTMLElement | null = null;
const recommending = ref(false);
const confirmingKey = ref("");
const recommendations = ref<TableRelationRecommendationVO[]>([]);
const recommendationsFailed = ref(false);
const selectedRecommendations = ref<TableRelationRecommendationVO[]>([]);
let recommendationRead: AbortController | undefined;
let recommendationScopeActive = true;
const shouldLoadRecommendations = computed(
  () => editable.value && (viewMode.value === "graph" || recommendVisible.value),
);
const batchConfirming = ref(false);
function goToPage(value: number, replace = false) {
  const location = {
    query: { ...route.query, relation_page: value > 1 ? String(value) : undefined },
  };
  return replace ? router.replace(location) : router.push(location);
}
const invalidPage = computed(() =>
  Boolean(list.data.value && page.value > maxCatalogPage(total.value, size)),
);
watch([invalidPage, list.isError, list.isFetching], ([invalid, failed, fetching]) => {
  if (invalid && !failed && !fetching) void goToPage(maxCatalogPage(total.value, size), true);
});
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
  if (editable.value) void loadRecommendations();
  if (viewMode.value === "table") void list.refetch();
  else void graph.refetch();
  void tablesResource.refetch();
}

function openCreate() {
  if (!editable.value) return;
  editing.value = null;
  dialogVisible.value = true;
}

function openEdit(row: TableRelationVO) {
  if (!editable.value) return;
  editing.value = row;
  dialogVisible.value = true;
}

function tableLabel(id: string, name?: string) {
  return qualifiedTableNameById(id, tables.value, name);
}

function openColumn(tableId: string, column: string) {
  return relationColumnRoute(props.datasourceId, tableId, column);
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

function cancelRecommendationRead() {
  recommendationRead?.abort();
  recommendationRead = undefined;
  recommending.value = false;
}

async function loadRecommendations() {
  if (!recommendationScopeActive || !shouldLoadRecommendations.value || recommendationRead) return;
  const read = new AbortController();
  recommendationRead = read;
  recommending.value = true;
  try {
    const rows = await listTableRelationRecommendations(props.subjectId, 50, read.signal);
    if (recommendationRead === read && shouldLoadRecommendations.value) {
      recommendations.value = rows;
      recommendationsFailed.value = false;
    }
  } catch (error) {
    if (recommendationRead === read && shouldLoadRecommendations.value) {
      recommendationsFailed.value = true;
      // The open dialog shows the failure in place of its list.
      if (!recommendVisible.value) notifyError(error, t("common.loadFailed"));
    }
  } finally {
    if (recommendationRead === read) {
      recommendationRead = undefined;
      recommending.value = false;
    }
  }
}

function openRecommendations() {
  if (!editable.value) return;
  selectedRecommendations.value = [];
  opener = document.activeElement instanceof HTMLElement ? document.activeElement : null;
  recommendVisible.value = true;
  void loadRecommendations();
}

// The recommendations endpoint requires EDIT even when viewing an otherwise readable graph.
watch(
  shouldLoadRecommendations,
  (needed) => {
    if (needed) void loadRecommendations();
    else cancelRecommendationRead();
  },
  { immediate: true },
);
watch(editable, (allowed) => {
  if (allowed) return;
  recommendVisible.value = false;
  selectedRecommendations.value = [];
  recommendations.value = [];
  recommendationsFailed.value = false;
});
onScopeDispose(() => {
  recommendationScopeActive = false;
  cancelRecommendationRead();
});

async function confirmRecommendation(item: TableRelationRecommendationVO) {
  if (!editable.value || confirmingKey.value || batchConfirming.value) return;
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
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    confirmingKey.value = "";
  }
}

async function confirmSelectedRecommendations() {
  if (!editable.value || batchConfirming.value || !selectedRecommendations.value.length) return;
  const selection = [...selectedRecommendations.value];
  batchConfirming.value = true;
  const results = await Promise.allSettled(
    selection.map((item) =>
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
    if (result.status === "fulfilled") succeeded.add(recommendationKey(selection[index]));
  });
  recommendations.value = recommendations.value.filter(
    (item) => !succeeded.has(recommendationKey(item)),
  );
  selectedRecommendations.value = [];
  batchConfirming.value = false;
  if (succeeded.size) {
    ElMessage.success(t("relation.batchConfirmSuccess", { count: succeeded.size }));
    relationsChanged();
  }
  const failed = results.length - succeeded.size;
  if (failed) ElMessage.warning(t("relation.batchConfirmPartial", { count: failed }));
}

async function confirmGraphBatch(items: TableRelationRecommendationVO[]) {
  selectedRecommendations.value = items;
  await confirmSelectedRecommendations();
}

async function remove(row: TableRelationVO) {
  if (!editable.value) return;
  const accepted = await confirm({
    title: t("common.warning"),
    description: t("relation.deleteConfirm"),
    tone: "danger",
  });
  if (!accepted) return;
  try {
    await deleteTableRelation(row.id);
    ElMessage.success(t("relation.deleteSuccess"));
    relationsChanged();
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  }
}
</script>

<template>
  <PageSection class="relation-workspace" :title="t('relation.title')">
    <template #actions>
      <Button v-if="editable" type="button" @click="openCreate">
        <Plus :size="16" :stroke-width="1.75" aria-hidden="true" />
        {{ t("relation.createButton") }}
      </Button>
    </template>

    <div ref="container" class="relation-body flex min-w-0 flex-col gap-3">
      <div v-if="linkedRelation" class="relation-deep-link" role="status">
        <strong>{{ t("ontology.physicalRelation") }}</strong>
        <p class="mt-1 break-all font-mono text-xs text-muted-foreground">
          {{ tableRelationLabel(linkedRelation, tables) }}
        </p>
      </div>

      <div class="relation-views">
        <SegmentedTabs v-model="viewMode" :tabs="tabs" :aria-label="t('relation.title')" />
        <div class="relation-secondary">
          <Button v-if="editable" type="button" variant="outline" @click="openRecommendations">
            <WandSparkles :size="16" :stroke-width="1.75" aria-hidden="true" />
            {{ t("relation.recommendButton") }}
          </Button>
          <Button
            type="button"
            variant="outline"
            size="icon"
            :aria-label="t('common.refresh')"
            :title="t('common.refresh')"
            @click="refreshAll"
          >
            <RefreshCw :size="16" :stroke-width="1.75" aria-hidden="true" />
          </Button>
        </div>
      </div>

      <template v-if="viewMode === 'graph'">
        <CollectionFeedback
          v-if="graph.isError.value || tablesResource.isError.value"
          kind="error"
          :title="t('relation.editor.listFailed')"
          :description="t('relation.editor.listRetry')"
        >
          <Button type="button" variant="outline" @click="refreshAll">{{
            t("relation.editor.retry")
          }}</Button>
        </CollectionFeedback>
        <TableRelationGraph
          v-else
          :subject-id="subjectId"
          :datasource-id="datasourceId"
          :tables="tables"
          :relations="graphRelations"
          :recommendations="recommendations"
          :loading="graph.isPending.value || tablesResource.isPending.value"
          :editable="editable"
          @confirm="confirmRecommendation"
          @batch-confirm="confirmGraphBatch"
          @edit="openEdit"
        />
      </template>

      <DataTableShell
        v-else
        catalog
        :viewport-label="t('relation.tableView')"
        :total="invalidPage ? 0 : total"
        :page="page"
        :page-size="size"
        :page-sizes="[size]"
        :pagination-disabled="list.isFetching.value"
        :skeleton="list.isPending.value || (invalidPage && !list.isError.value)"
        @page-change="goToPage($event)"
      >
        <CollectionFeedback
          v-if="list.isError.value"
          kind="error"
          :title="t('relation.editor.listFailed')"
          :description="t('relation.editor.listRetry')"
        >
          <Button type="button" variant="outline" @click="list.refetch()">{{
            t("relation.editor.retry")
          }}</Button>
        </CollectionFeedback>
        <CollectionFeedback
          v-else-if="!relations.length"
          kind="empty"
          :title="t('relation.emptyList')"
          :description="t('relation.editor.emptyHint')"
        />
        <ul v-else-if="mobile" class="relation-rows" :aria-label="t('relation.title')">
          <li v-for="row in relations" :key="row.id">
            <div class="relation-mobile-endpoints">
              <div class="min-w-0">
                <span>{{ t("relation.factTable") }}</span>
                <ListIdentityCell
                  :label="tableLabel(row.fact_table_id, row.fact_table_name)"
                  :identifier="row.fact_column"
                  :to="openColumn(row.fact_table_id, row.fact_column)"
                />
              </div>
              <div class="min-w-0">
                <span>{{ t("relation.dimensionTable") }}</span>
                <ListIdentityCell
                  :label="tableLabel(row.dimension_table_id, row.dimension_table_name)"
                  :identifier="row.dimension_column"
                  :to="openColumn(row.dimension_table_id, row.dimension_column)"
                />
              </div>
            </div>
            <div class="relation-mobile-meta">
              <StatusBadge variant="tag">{{ cardinalityLabel(row.cardinality) }}</StatusBadge>
              <div v-if="editable" class="relation-row-actions">
                <Button type="button" variant="ghost" size="sm" @click="openEdit(row)">{{
                  t("common.edit")
                }}</Button>
                <Button
                  type="button"
                  variant="ghost"
                  size="sm"
                  class="text-destructive"
                  @click="remove(row)"
                  >{{ t("common.delete") }}</Button
                >
              </div>
            </div>
          </li>
        </ul>
        <el-table v-else :data="relations" row-key="id" class="console-list-table w-full">
          <!-- @vue-generic {TableRelationVO} -->
          <el-table-column :label="t('relation.factTable')" min-width="240">
            <template #default="{ row }">
              <ListIdentityCell
                :label="tableLabel(row.fact_table_id, row.fact_table_name)"
                :identifier="row.fact_column"
                :to="openColumn(row.fact_table_id, row.fact_column)"
              />
            </template>
          </el-table-column>
          <el-table-column :label="t('relation.dimensionTable')" min-width="220">
            <template #default="{ row }">
              <ListIdentityCell
                :label="tableLabel(row.dimension_table_id, row.dimension_table_name)"
                :identifier="row.dimension_column"
                :to="openColumn(row.dimension_table_id, row.dimension_column)"
              />
            </template>
          </el-table-column>
          <el-table-column :label="t('relation.cardinality')" width="116" align="center">
            <template #default="{ row }"
              ><StatusBadge variant="tag">{{
                cardinalityLabel(row.cardinality)
              }}</StatusBadge></template
            >
          </el-table-column>
          <el-table-column v-if="width >= 1100" :label="t('relation.owner')" width="72">
            <template #default="{ row }"><ListCellText :value="row.owner || null" /></template>
          </el-table-column>
          <el-table-column
            v-if="width >= 1100"
            :label="t('metric.revision')"
            width="64"
            align="center"
          >
            <template #default="{ row }">{{ row.revision || "—" }}</template>
          </el-table-column>
          <el-table-column v-if="width >= 1100" :label="t('common.updatedAt')" width="150">
            <template #default="{ row }"
              ><ListCellText :value="row.updated_at ? formatDateTime(row.updated_at) : null"
            /></template>
          </el-table-column>
          <!-- @vue-generic {TableRelationVO} -->
          <el-table-column v-if="editable" :label="t('common.actions')" width="112" align="right">
            <template #default="{ row }">
              <div class="relation-row-actions">
                <Button type="button" variant="ghost" size="sm" @click="openEdit(row)">{{
                  t("common.edit")
                }}</Button>
                <Button
                  type="button"
                  variant="ghost"
                  size="sm"
                  class="text-destructive"
                  @click="remove(row)"
                  >{{ t("common.delete") }}</Button
                >
              </div>
            </template>
          </el-table-column>
        </el-table>
      </DataTableShell>

      <Dialog v-model:open="recommendVisible">
        <DialogContent
          class="max-h-[92dvh] w-[calc(100%-2rem)] max-w-[1080px] overflow-y-auto p-4 sm:p-5"
          @close-auto-focus.prevent="opener?.focus()"
        >
          <DialogHeader class="pr-5 text-left">
            <DialogTitle>{{ t("relation.recommendTitle") }}</DialogTitle>
            <DialogDescription>{{ t("relation.recommendSubtitle") }}</DialogDescription>
          </DialogHeader>
          <Button
            v-if="editable"
            type="button"
            size="sm"
            class="justify-self-end"
            :disabled="batchConfirming || !selectedRecommendations.length"
            @click="confirmSelectedRecommendations"
          >
            <LoaderCircle
              v-if="batchConfirming"
              class="motion-safe:animate-spin"
              aria-hidden="true"
            />
            {{ t("relation.batchConfirm", { count: selectedRecommendations.length }) }}
          </Button>
          <CollectionFeedback
            v-if="recommendationsFailed"
            kind="error"
            :title="t('relation.recommendationsFailed')"
            :description="t('relation.editor.listRetry')"
          >
            <Button
              type="button"
              variant="outline"
              :disabled="recommending"
              @click="loadRecommendations()"
            >
              <LoaderCircle
                v-if="recommending"
                :size="16"
                :stroke-width="1.75"
                class="motion-safe:animate-spin"
                aria-hidden="true"
              />
              {{ t("relation.editor.retry") }}
            </Button>
          </CollectionFeedback>
          <el-table
            v-else
            v-loading="recommending"
            :data="recommendations"
            max-height="520"
            class="console-responsive-table w-full"
            @selection-change="selectedRecommendations = $event"
          >
            <el-table-column v-if="editable" type="selection" width="42" />
            <el-table-column :label="t('relation.factTable')" min-width="190">
              <template #default="{ row }">
                <div class="font-semibold text-[var(--ink-heading)]">
                  {{ tableLabel(row.fact_table_id, row.fact_table_name) }}
                </div>
                <code class="relation-column-code">{{ row.fact_column }}</code>
              </template>
            </el-table-column>
            <el-table-column :label="t('relation.dimensionTable')" min-width="170">
              <template #default="{ row }">
                <div class="font-semibold text-[var(--ink-heading)]">
                  {{ tableLabel(row.dimension_table_id, row.dimension_table_name) }}
                </div>
                <code class="relation-column-code">{{ row.dimension_column }}</code>
              </template>
            </el-table-column>
            <el-table-column :label="t('relation.source')" width="95" align="center">
              <template #default="{ row }">
                <StatusBadge variant="tag">{{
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
                  <StatusBadge v-for="code in row.evidence || []" :key="code" variant="tag">{{
                    evidenceLabel(code)
                  }}</StatusBadge>
                </div>
              </template>
            </el-table-column>
            <el-table-column :label="t('relation.cardinality')" width="145">
              <template #default="{ row }">
                <Select v-model="row.cardinality" :disabled="!editable">
                  <SelectTrigger :aria-label="t('relation.cardinality')">
                    <SelectValue />
                  </SelectTrigger>
                  <SelectContent>
                    <SelectItem v-for="item in REL_CARDINALITIES" :key="item" :value="item">
                      {{ cardinalityLabel(item) }}
                    </SelectItem>
                  </SelectContent>
                </Select>
              </template>
            </el-table-column>
            <!-- @vue-generic {TableRelationRecommendationVO} -->
            <el-table-column
              v-if="editable"
              class-name="console-action-column"
              fixed="right"
              :label="t('common.actions')"
              width="96"
              align="center"
            >
              <template #default="{ row }">
                <Button
                  type="button"
                  variant="link"
                  size="sm"
                  :disabled="confirmingKey === recommendationKey(row)"
                  @click="confirmRecommendation(row)"
                >
                  <LoaderCircle
                    v-if="confirmingKey === recommendationKey(row)"
                    class="motion-safe:animate-spin"
                    aria-hidden="true"
                  />
                  {{ t("relation.confirm") }}
                </Button>
              </template>
            </el-table-column>
            <template #empty>
              <Empty>
                <EmptyHeader>
                  <EmptyDescription>{{ t("relation.emptyRecommendations") }}</EmptyDescription>
                </EmptyHeader>
              </Empty>
            </template>
          </el-table>
        </DialogContent>
      </Dialog>

      <TableRelationEditor
        v-model="dialogVisible"
        :subject-id="subjectId"
        :row="editing"
        :tables="tables"
        :tables-pending="tablesResource.isPending.value"
        :tables-error="tablesResource.isError.value"
        :editable="editable"
        @retry-tables="tablesResource.refetch()"
        @saved="relationsChanged"
      />
    </div>
  </PageSection>
</template>

<style scoped>
@media (width >= 768px) and (height >= 30rem) {
  /* Table view claims the remaining section height; graph view keeps normal document flow. */
  .relation-workspace:has(.data-table-shell--viewport) {
    display: flex;
    flex: 1 1 0;
    min-block-size: 0;
    flex-direction: column;
  }

  .relation-workspace:has(.data-table-shell--viewport) > :deep(.page-section-header) {
    flex-shrink: 0;
  }

  .relation-body:has(> .data-table-shell--viewport) {
    flex: 1 1 0;
    min-block-size: 0;
  }

  .relation-body:has(> .data-table-shell--viewport) > .relation-views {
    flex-shrink: 0;
  }
}

.relation-workspace :deep(.page-section-header) {
  flex-wrap: wrap;
}
.relation-views,
.relation-secondary,
.relation-row-actions,
.relation-mobile-meta {
  display: flex;
  align-items: center;
  gap: 8px;
}
.relation-views {
  justify-content: space-between;
  flex-wrap: wrap;
}
.relation-views :deep(.segmented-tabs) {
  width: auto;
}
.relation-secondary {
  flex-wrap: wrap;
}
/* Related table names often share a long prefix, so they wrap to stay distinguishable. */
.relation-workspace :deep(.identity-label) {
  overflow-wrap: anywhere;
  white-space: normal;
}
.relation-deep-link {
  padding: 10px 12px;
  border: 1px solid var(--stroke-default);
  border-inline-start: 3px solid var(--brand-primary);
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
  color: var(--ink-heading);
}
.relation-column-code {
  display: inline-block;
  max-width: 100%;
  margin-block-start: 2px;
  padding: 1px 6px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
  color: var(--ink-secondary);
  font-family: var(--font-mono);
  font-size: var(--font-size-support);
  overflow-wrap: anywhere;
}
.relation-row-actions {
  justify-content: flex-end;
  gap: 2px;
}
.relation-row-actions > button {
  padding-inline: 6px;
}
.relation-rows > li {
  padding: 10px 12px;
}
.relation-rows > li + li {
  border-block-start: 1px solid var(--stroke-default);
}
.relation-mobile-endpoints {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}
.relation-mobile-endpoints > div > span {
  font-size: var(--font-size-support);
  color: var(--ink-secondary);
}
.relation-mobile-meta {
  justify-content: space-between;
  margin-block-start: 4px;
}
@media (width < 768px) {
  .relation-secondary > button,
  .relation-row-actions > button {
    min-height: 40px;
  }
}
</style>
