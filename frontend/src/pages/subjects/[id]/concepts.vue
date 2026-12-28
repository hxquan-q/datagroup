<script setup lang="ts">
import { Input } from "~/components/ui/input";
import { ArrowUpRight, LoaderCircle, Plus, RefreshCw } from "@lucide/vue";
import { computed, defineAsyncComponent, nextTick, ref, useTemplateRef, watch } from "vue";
import { createReusableTemplate, useMediaQuery } from "@vueuse/core";
import { useQuery, useQueryClient } from "@tanstack/vue-query";
import { useRoute } from "vue-router";
import { useI18n } from "vue-i18n";
import { toast } from "vue-sonner";
import { allPages, notifyError } from "~/api/http";
import {
  deleteConcept,
  deleteConceptRelation,
  listConceptRelations,
  type Concept,
  type ConceptRelation,
  type ConceptRelationInput,
} from "~/api/ontology";
import { getSubjectTables } from "~/api/subject";
import { listRelationColumns, listTableRelations } from "~/api/table-relation";
import { ontologyKeys, relationColumnKeys } from "~/api/query-keys";
import type { InfoListItem } from "~/components/common/InfoList.vue";
import MasterDetailWorkspace from "~/components/common/MasterDetailWorkspace.vue";
import OntologyEditorDrawer from "~/components/subject/OntologyEditorDrawer.vue";
import OntologyTemplateDrawer from "~/components/subject/OntologyTemplateDrawer.vue";
import { tableRelationLabel } from "~/components/subject/conceptGraphLogic";
import { relationCandidates } from "~/components/subject/ontologyCandidates";
import CollectionFeedback from "~/components/common/CollectionFeedback.vue";
import type { TableInfoVO } from "~/api/subject";
import { useConcepts } from "~/components/subject/useConcepts";
import { Button } from "~/components/ui/button";
import Empty from "~/components/ui/empty/Empty.vue";
import EmptyDescription from "~/components/ui/empty/EmptyDescription.vue";
import EmptyHeader from "~/components/ui/empty/EmptyHeader.vue";
import { Skeleton } from "~/components/ui/skeleton";
import { confirm } from "~/composables/confirm";
import { useAuthStore } from "~/stores/auth";
import { qualifiedTableName } from "~/utils/table-name";

const ConceptGraph = defineAsyncComponent(() => import("~/components/subject/ConceptGraph.vue"));

defineOptions({ inheritAttrs: false });
const props = defineProps<{ subjectId: string }>();
const emit = defineEmits<{ refresh: [] }>();
const { t } = useI18n();
const auth = useAuthStore();
const admin = computed(() => auth.isAdmin);
const route = useRoute();
const desktop = useMediaQuery("(min-width: 1024px)");
const client = useQueryClient();
const conceptsQuery = useConcepts(
  () => props.subjectId,
  () => true,
  true,
);
const relationsQuery = useQuery({
  queryKey: () => ontologyKeys.relations(props.subjectId),
  queryFn: ({ queryKey: [, subject], signal }) =>
    allPages((page) => listConceptRelations(subject, page, 100, signal)),
  staleTime: 0,
  meta: { inlineError: true },
});
const tablesQuery = useQuery({
  queryKey: () => ontologyKeys.tables(props.subjectId),
  queryFn: ({ queryKey: [, subject], signal }) =>
    allPages((page) => getSubjectTables(subject, page, 100, undefined, signal)),
  staleTime: 0,
  meta: { inlineError: true },
});
const joinsQuery = useQuery({
  queryKey: () => ontologyKeys.joins(props.subjectId),
  queryFn: ({ queryKey: [, subject], signal }) =>
    allPages((page) => listTableRelations(subject, page, 100, signal)),
  staleTime: 0,
  meta: { inlineError: true },
});
const queries = [conceptsQuery, relationsQuery, tablesQuery, joinsQuery];
const concepts = computed(() => conceptsQuery.data.value ?? []);
const relations = computed(() => relationsQuery.data.value ?? []);
const tables = computed(() => tablesQuery.data.value ?? []);
const tableRelations = computed(() => joinsQuery.data.value ?? []);
const candidateTables = computed(() => {
  const mapped = new Set(concepts.value.map((item) => item.table_id));
  return tables.value.filter((table) => !mapped.has(table.id));
});
const candidateJoins = computed(() =>
  relationCandidates(concepts.value, tableRelations.value, relations.value),
);
const selected = ref("");
const detailOpen = ref(false);
const workspace = useTemplateRef<InstanceType<typeof MasterDetailWorkspace>>("workspace");
const [DefineDetail, RenderDetail] = createReusableTemplate();
const templateImportOpen = ref(false);
const search = ref("");
const view = ref("detail");
const tabs = computed(() => [
  { key: "detail", label: t("ontology.detail") },
  { key: "graph", label: t(desktop.value ? "ontology.graph" : "ontology.relations") },
]);
const createMode = computed(() => (view.value === "detail" ? "concept" : "relation"));
const createLabel = computed(() =>
  t(createMode.value === "concept" ? "ontology.addConcept" : "ontology.addRelation"),
);
const focus = ref("");
const loading = computed(() => queries.some((query) => query.isFetching.value));
const failed = computed(() => queries.some((query) => query.isError.value));
const drawer = ref<{
  mode: "concept" | "relation";
  concept?: Concept;
  relation?: ConceptRelation;
  candidateTable?: TableInfoVO;
  candidateJoin?: ConceptRelationInput;
}>();
const active = computed(() => concepts.value.find(({ id }) => id === selected.value));
const activeTable = computed(() =>
  tables.value.find((table) => table.id === active.value?.table_id),
);
/**
 * Flags mapped columns missing from the active table. Unloaded or failed, it flags none;
 * the editor drawer reports the failure.
 */
const columnsQuery = useQuery({
  queryKey: () => relationColumnKeys.table(props.subjectId, activeTable.value?.id ?? ""),
  queryFn: ({ queryKey: [, subjectId, tableId], signal }) =>
    listRelationColumns(subjectId, tableId, signal),
  enabled: () => view.value === "detail" && Boolean(activeTable.value),
  meta: { inlineError: true },
});
function missingColumn(column: string) {
  const current = columnsQuery.data.value;
  return current !== undefined && !current.some(({ name }) => name === column);
}
/** Opens the mapped table, and `column` in it, on its data source page. */
function tableLink(column?: string) {
  const table = activeTable.value;
  if (!admin.value || !table || (column && missingColumn(column))) return undefined;
  return {
    path: `/datasources/${encodeURIComponent(table.datasource_id)}/tables`,
    query: { table: table.id, column },
  };
}
const conceptFacts = computed<InfoListItem[]>(() => {
  const item = active.value;
  if (!item) return [];
  return [
    { key: "code", label: t("ontology.code"), value: item.code, mono: true, copyable: true },
    {
      key: "mapped-table",
      label: t("ontology.mappedTable"),
      value: activeTable.value
        ? qualifiedTableName(activeTable.value)
        : tablesQuery.data.value && t("ontology.unlistedTable"),
      mono: true,
    },
    { key: "primary-key", label: t("ontology.primaryKey"), value: item.primary_key_column },
    ...(item.display_column
      ? [{ key: "display-column", label: t("ontology.displayColumn"), value: item.display_column }]
      : []),
    { key: "synonyms", label: t("ontology.synonyms") },
  ];
});
const visible = computed(() => {
  const query = search.value.trim().toLocaleLowerCase();
  return concepts.value.filter((item) =>
    [item.name, item.code, ...item.synonyms].some((value) =>
      value.toLocaleLowerCase().includes(query),
    ),
  );
});
const activeRelations = computed(() =>
  relations.value.filter(
    (item) => item.from_concept_id === selected.value || item.to_concept_id === selected.value,
  ),
);
const shownRelations = computed(() =>
  view.value === "graph" && !desktop.value ? relations.value : activeRelations.value,
);
const conceptById = computed(() => new Map(concepts.value.map((item) => [item.id, item])));
const relationById = computed(() => new Map(tableRelations.value.map((item) => [item.id, item])));

/** The concept relation named by `?concept_relation`, highlighted in its from concept's detail. */
const linkedRelation = ref("");
let openedLink = "";

watch(
  () => props.subjectId,
  () => {
    detailOpen.value = false;
    selected.value = "";
    focus.value = "";
    drawer.value = undefined;
  },
);
watch(
  concepts,
  (items) => {
    if (!items.length) view.value = "detail";
    if (!active.value) selected.value = items[0]?.id ?? "";
    if (focus.value && !conceptById.value.has(focus.value)) focus.value = "";
  },
  { immediate: true },
);
/** `?concept=<id>` opens that concept; `?concept_relation=<id>` opens its from concept and shows the relation. */
watch(
  [
    () => route.query.concept,
    () => route.query.concept_relation,
    conceptsQuery.data,
    relationsQuery.data,
  ],
  async ([concept, relation, conceptItems, relationItems]) => {
    const link = `${concept}|${relation}`;
    const linksRelation = typeof relation === "string";
    if (link === openedLink || !conceptItems || (linksRelation && !relationItems)) return;
    openedLink = link;
    const target = linksRelation ? relationItems?.find(({ id }) => id === relation) : undefined;
    const id = target?.from_concept_id ?? (typeof concept === "string" ? concept : "");
    linkedRelation.value = target?.id ?? "";
    if (!conceptById.value.has(id)) return;
    choose(id);
    if (!target) return;
    await nextTick();
    document
      .querySelector(`[data-concept-relation="${CSS.escape(target.id)}"]`)
      ?.scrollIntoView({ block: "nearest" });
  },
  { immediate: true },
);

function refresh(subjectId = props.subjectId) {
  emit("refresh");
  return Promise.all([
    client.invalidateQueries({ queryKey: ontologyKeys.subject(subjectId) }),
    client.invalidateQueries({ queryKey: relationColumnKeys.subject(subjectId) }),
  ]);
}

function choose(id: string) {
  if (id) selected.value = id;
  view.value = "detail";
  detailOpen.value = true;
  void nextTick(() => {
    if (workspace.value?.compact) void workspace.value.focusDetail();
  });
}
function returnToList() {
  detailOpen.value = false;
  void workspace.value?.focusList();
}
function graphFocus(id: string) {
  selected.value = id;
  focus.value = id;
}
function physicalRelationName(id: string) {
  const item = relationById.value.get(id);
  return item ? tableRelationLabel(item, tables.value) : id;
}
function reviewCandidate(key: string) {
  if (key.startsWith("table:")) {
    const table = candidateTables.value.find((item) => item.id === key.slice(6));
    if (table) drawer.value = { mode: "concept", candidateTable: table };
  } else {
    const join = candidateJoins.value.find((item) => item.table_relation_id === key.slice(5));
    if (join) drawer.value = { mode: "relation", candidateJoin: join };
  }
}
function saved(_id: string, conceptId: string) {
  drawer.value = undefined;
  choose(conceptId);
  void refresh();
}
async function remove(kind: "concept" | "relation", id: string) {
  const subjectId = props.subjectId;
  const confirmed = await confirm({
    title: t(
      kind === "concept" ? "ontology.deleteConceptConfirm" : "ontology.deleteRelationConfirm",
    ),
    confirmText: t("common.delete"),
    tone: "danger",
  });
  if (!confirmed) return;
  try {
    await (kind === "concept" ? deleteConcept : deleteConceptRelation)(subjectId, id);
    toast.success(t("common.deleteSuccess"));
    void refresh(subjectId);
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  }
}
</script>

<template>
  <div
    class="ontology-workbench"
    :class="{
      'concepts-detail-view': view === 'detail',
      'concepts-relations-view': view === 'graph',
    }"
  >
    <PageSection :title="t('ontology.title')" :description="t('ontology.subtitle')" compact-heading>
      <template #actions>
        <Button
          type="button"
          variant="ghost"
          size="icon"
          :aria-label="t('common.refresh')"
          :title="t('common.refresh')"
          :disabled="loading"
          @click="refresh()"
          ><LoaderCircle
            v-if="loading"
            class="animate-spin motion-reduce:animate-none"
            aria-hidden="true" /><RefreshCw v-else aria-hidden="true"
        /></Button>
        <Button
          v-if="admin"
          type="button"
          variant="outline"
          :disabled="loading || failed || (createMode === 'relation' && !tableRelations.length)"
          @click="drawer = { mode: createMode }"
          ><Plus aria-hidden="true" />{{ createLabel }}</Button
        >
        <el-select
          v-if="admin"
          model-value=""
          filterable
          class="w-48!"
          :placeholder="t('ontology.reviewCandidates')"
          :aria-label="t('ontology.reviewCandidates')"
          :disabled="loading || failed"
          :no-data-text="t('ontology.noCandidates')"
          @change="reviewCandidate"
        >
          <el-option-group v-if="candidateTables.length" :label="t('ontology.mappedTable')">
            <el-option
              v-for="table in candidateTables"
              :key="table.id"
              :value="'table:' + table.id"
              :label="qualifiedTableName(table)"
            />
          </el-option-group>
          <el-option-group v-if="candidateJoins.length" :label="t('ontology.physicalRelation')">
            <el-option
              v-for="join in candidateJoins"
              :key="join.table_relation_id"
              :value="'join:' + join.table_relation_id"
              :label="physicalRelationName(join.table_relation_id)"
            />
          </el-option-group>
        </el-select>
        <Button
          v-if="admin"
          type="button"
          variant="outline"
          :disabled="loading || failed"
          @click="templateImportOpen = true"
        >
          {{ t("ontology.template.title") }}
        </Button>
      </template>
    </PageSection>

    <div class="ontology-body">
      <CollectionFeedback
        v-if="failed && !concepts.length"
        kind="error"
        announce
        :title="t('ontology.loadFailed')"
        :description="t('ontology.loadFailedHint')"
      >
        <Button type="button" variant="outline" :disabled="loading" @click="refresh()">
          {{ t("ontology.retry") }}
        </Button>
      </CollectionFeedback>
      <div v-else-if="loading && !concepts.length" class="flex flex-col gap-3" aria-busy="true">
        <Skeleton v-for="row in 4" :key="row" class="h-4 w-full" />
      </div>
      <Empty v-else-if="!concepts.length" class="py-6">
        <EmptyHeader>
          <EmptyDescription>{{
            t(admin ? "ontology.empty" : "ontology.emptyViewer")
          }}</EmptyDescription>
        </EmptyHeader>
      </Empty>

      <template v-else>
        <div v-if="failed" role="alert" class="flex shrink-0 flex-wrap items-center gap-2 text-sm">
          {{ t("ontology.loadFailedHint") }}
          <Button type="button" size="sm" variant="outline" :disabled="loading" @click="refresh()">
            {{ t("ontology.retry") }}
          </Button>
        </div>
        <div class="concept-view-bar flex shrink-0 flex-wrap items-center justify-between gap-2">
          <SegmentedTabs
            v-model="view"
            :tabs="tabs"
            class="concept-view-tabs"
            :aria-label="t('ontology.title')"
          />
          <div v-if="view === 'graph' && desktop && focus" class="flex items-center gap-2">
            <Button type="button" variant="link" @click="focus = ''">{{
              t("ontology.resetFocus")
            }}</Button>
            <Button type="button" variant="link" @click="choose(focus)">{{
              t("ontology.openDetail")
            }}</Button>
          </div>
        </div>
        <ConceptGraph
          v-if="view === 'graph' && desktop"
          :concepts="concepts"
          :relations="relations"
          :focus="focus"
          @focus="graphFocus"
        />
        <DefineDetail>
          <div v-if="active || view === 'graph'" class="concept-description">
            <PageSection
              v-if="view === 'detail' && active"
              :level="3"
              :title="active.name"
              class="concept-detail"
            >
              <template v-if="admin" #actions>
                <Button
                  type="button"
                  variant="link"
                  @click="drawer = { mode: 'concept', concept: active }"
                >
                  {{ t("common.edit") }}
                </Button>
                <Button
                  type="button"
                  variant="link-destructive"
                  @click="remove('concept', active.id)"
                >
                  {{ t("common.delete") }}
                </Button>
              </template>
              <p class="mb-4 whitespace-pre-wrap break-words">
                {{ active.definition }}
              </p>
              <InfoList :items="conceptFacts">
                <template #mapped-table="{ item }">
                  <RouterLink
                    v-if="tableLink()"
                    class="concept-link inline-flex min-w-0 items-center gap-1"
                    :to="tableLink()!"
                  >
                    <ArrowUpRight
                      :size="16"
                      :stroke-width="1.75"
                      aria-hidden="true"
                      class="shrink-0"
                    /><code class="break-all text-xs">{{ item.value }}</code>
                  </RouterLink>
                  <span v-else class="break-all text-xs">{{ item.value || "—" }}</span>
                </template>
                <template #primary-key="{ item }">
                  <span class="concept-column">
                    <RouterLink
                      v-if="tableLink(active.primary_key_column)"
                      class="concept-link break-all"
                      :to="tableLink(active.primary_key_column)!"
                      ><code class="text-xs">{{ item.value }}</code></RouterLink
                    >
                    <code v-else class="break-all text-xs">{{ item.value }}</code>
                    <span
                      v-if="missingColumn(active.primary_key_column)"
                      class="text-xs text-[var(--ep-color-warning)]"
                    >
                      {{ t("ontology.missingColumn") }}
                    </span>
                  </span>
                </template>
                <template #display-column="{ item }">
                  <span class="concept-column">
                    <RouterLink
                      v-if="active.display_column && tableLink(active.display_column)"
                      class="concept-link break-all"
                      :to="tableLink(active.display_column)!"
                      ><code class="text-xs">{{ item.value }}</code></RouterLink
                    >
                    <code v-else class="break-all text-xs">{{ item.value }}</code>
                    <span
                      v-if="active.display_column && missingColumn(active.display_column)"
                      class="text-xs text-[var(--ep-color-warning)]"
                    >
                      {{ t("ontology.missingColumn") }}
                    </span>
                  </span>
                </template>
                <template #synonyms>
                  <span v-if="active.synonyms.length" class="flex min-w-0 flex-wrap gap-2 py-0.5">
                    <StatusBadge
                      v-for="synonym in active.synonyms"
                      :key="synonym"
                      variant="tag"
                      class="semantic-alias-tag max-w-full"
                      :title="synonym"
                      >{{ synonym }}</StatusBadge
                    >
                  </span>
                  <span v-else class="text-[var(--ink-secondary)]">{{ t("ontology.none") }}</span>
                </template>
              </InfoList>
            </PageSection>

            <PageSection
              :level="3"
              :title="view === 'detail' ? t('ontology.relations') : undefined"
            >
              <p v-if="!shownRelations.length" class="py-4 text-[var(--ink-secondary)]">
                {{
                  t(tableRelations.length ? "ontology.noRelations" : "ontology.noPhysicalRelations")
                }}
              </p>
              <ul v-else class="divide-y divide-[var(--stroke-default)]">
                <li
                  v-for="item in shownRelations"
                  :key="item.id"
                  class="entity-row py-3"
                  :data-concept-relation="item.id"
                  :aria-current="item.id === linkedRelation ? 'true' : undefined"
                >
                  <div class="min-w-0 space-y-1">
                    <div class="flex flex-wrap items-center gap-2">
                      <strong class="entity-text">{{ item.name }}</strong>
                      <StatusBadge variant="tag">{{
                        t(`ontology.cardinalities.${item.cardinality}`)
                      }}</StatusBadge>
                    </div>
                    <div class="flex flex-wrap items-center gap-2">
                      <button
                        type="button"
                        class="concept-link"
                        @click="choose(item.from_concept_id)"
                      >
                        {{ conceptById.get(item.from_concept_id)?.name }}
                      </button>
                      <span aria-hidden="true">→</span>
                      <button
                        type="button"
                        class="concept-link"
                        @click="choose(item.to_concept_id)"
                      >
                        {{ conceptById.get(item.to_concept_id)?.name }}
                      </button>
                    </div>
                    <p class="entity-text whitespace-pre-wrap text-[var(--ink-secondary)]">
                      {{ item.definition }}
                    </p>
                    <RouterLink
                      v-if="admin"
                      class="concept-link inline-flex min-w-0 items-center gap-1 text-xs"
                      :to="{
                        path: `/subjects/${encodeURIComponent(subjectId)}/relations`,
                        query: { ...route.query, table_relation: item.table_relation_id },
                      }"
                    >
                      <ArrowUpRight
                        :size="16"
                        :stroke-width="1.75"
                        aria-hidden="true"
                        class="shrink-0"
                      /><span class="break-all font-mono">{{
                        physicalRelationName(item.table_relation_id)
                      }}</span>
                    </RouterLink>
                    <span v-else class="break-all font-mono text-xs">{{
                      physicalRelationName(item.table_relation_id)
                    }}</span>
                  </div>
                  <div v-if="admin" class="entity-actions">
                    <Button
                      type="button"
                      variant="link"
                      @click="drawer = { mode: 'relation', relation: item }"
                      >{{ t("common.edit") }}</Button
                    >
                    <Button
                      type="button"
                      variant="link-destructive"
                      @click="remove('relation', item.id)"
                      >{{ t("common.delete") }}</Button
                    >
                  </div>
                </li>
              </ul>
            </PageSection>
          </div>
        </DefineDetail>
        <MasterDetailWorkspace
          v-if="view === 'detail'"
          ref="workspace"
          :detail-open="detailOpen"
          :list-label="t('ontology.title')"
          :detail-label="active?.name || t('ontology.detail')"
          :list-scroll-key="search"
          :detail-scroll-key="selected"
        >
          <template #list-header>
            <Input
              v-model="search"
              type="search"
              :placeholder="t('ontology.filter')"
              :aria-label="t('ontology.filter')"
            />
          </template>
          <template #list-body>
            <ul v-if="visible.length" class="concept-items">
              <li v-for="item in visible" :key="item.id">
                <button
                  type="button"
                  class="concept-item"
                  :aria-current="item.id === selected ? 'true' : undefined"
                  @click="choose(item.id)"
                >
                  <span class="break-words" :title="item.name">{{ item.name }}</span>
                  <span class="concept-item-code" :title="item.code">{{ item.code }}</span>
                </button>
              </li>
            </ul>
            <p v-else class="mt-3 text-[var(--ink-secondary)]">
              {{ t("subjectWorkspace.noMatches") }}
            </p>
          </template>
          <template v-if="workspace?.compact" #detail-header>
            <Button size="sm" variant="ghost" data-pane-focus @click="returnToList">
              {{ t("ontology.backToList") }}
            </Button>
          </template>
          <template #detail-body><RenderDetail /></template>
        </MasterDetailWorkspace>
        <div
          v-else-if="!desktop"
          class="relations-list"
          role="region"
          :aria-label="t('ontology.relations')"
          tabindex="0"
        >
          <RenderDetail />
        </div>
      </template>
    </div>

    <OntologyTemplateDrawer
      v-if="admin"
      v-model:open="templateImportOpen"
      :subject-id="subjectId"
      @imported="refresh()"
    />
    <OntologyEditorDrawer
      v-if="admin && drawer"
      :subject-id="subjectId"
      :mode="drawer.mode"
      :concept="drawer.concept"
      :relation="drawer.relation"
      :candidate-table="drawer.candidateTable"
      :candidate-join="drawer.candidateJoin"
      :initial-from="selected"
      :tables="tables"
      :concepts="concepts"
      :relations="relations"
      :table-relations="tableRelations"
      @close="drawer = undefined"
      @saved="saved"
    />
  </div>
</template>

<style scoped>
.ontology-workbench {
  display: flex;
  flex-direction: column;
  min-inline-size: 0;
  container-type: inline-size;
}

.ontology-body {
  display: flex;
  min-block-size: 0;
  flex: 1;
  flex-direction: column;
  gap: 12px;
}

.relations-list {
  flex: 1 1 0;
  min-block-size: 6rem;
  overflow: auto;
  overscroll-behavior: contain;
}

.concepts-relations-view,
.concepts-detail-view {
  flex: 1 1 auto;
  min-block-size: 0;
}

.concept-description,
.concept-items {
  padding: 12px;
}

.concept-view-tabs {
  width: auto;
}
.concept-detail :deep(.page-section-title) {
  overflow-wrap: anywhere;
}
.concept-column {
  display: flex;
  min-width: 0;
  flex-direction: column;
}
.entity-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: start;
  gap: 8px;
}
.entity-row[aria-current="true"] {
  margin-inline: -8px;
  padding-inline: 8px;
  border-radius: var(--radius-control);
  background: var(--ep-color-primary-light-9);
}
.entity-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.entity-text,
.concept-link {
  overflow-wrap: anywhere;
  min-width: 0;
}
@container (width < 380px) {
  .ontology-workbench :deep(.page-section-actions button) {
    min-height: 36px;
  }
  .entity-row {
    grid-template-columns: minmax(0, 1fr);
  }
  .entity-actions {
    justify-content: flex-end;
  }
}
.concept-item {
  display: grid;
  width: 100%;
  gap: 4px;
  padding: 8px 12px;
  border-radius: var(--radius-control);
  text-align: start;
}
.concept-item:hover {
  background: var(--ep-fill-color-light);
}
.concept-item[aria-current="true"] {
  background: var(--ep-color-primary-light-9);
  font-weight: 600;
}
/* Drawn inside the item, so the scrolling list does not clip the focus ring. */
.concept-item:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: -2px;
}
.concept-item-code {
  overflow: hidden;
  color: var(--ink-secondary);
  font-family: var(--font-mono);
  font-size: var(--font-size-support);
  font-weight: 400;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.concept-item[aria-current="true"],
.concept-link {
  color: var(--brand-link);
}
.concept-link:hover {
  text-decoration: underline;
}
</style>
