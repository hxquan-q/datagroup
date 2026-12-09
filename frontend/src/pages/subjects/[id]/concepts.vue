<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { useMediaQuery } from "@vueuse/core";
import { useQuery, useQueryClient } from "@tanstack/vue-query";
import { useRoute } from "vue-router";
import { useI18n } from "vue-i18n";
import { ElMessage } from "element-plus";
import { ArrowUpRight, Plus, RefreshCw } from "@lucide/vue";
import { allPages, notifyError } from "~/api/http";
import {
  deleteConcept,
  deleteConceptRelation,
  listConceptRelations,
  type Concept,
  type ConceptRelation,
} from "~/api/ontology";
import { getSubjectTables } from "~/api/subject";
import { listRelationColumns, listTableRelations } from "~/api/table-relation";
import { ontologyKeys, relationColumnKeys } from "~/api/query-keys";
import type { InfoListItem } from "~/components/common/InfoList.vue";
import ConceptGraph from "~/components/subject/ConceptGraph.vue";
import OntologyEditorDrawer from "~/components/subject/OntologyEditorDrawer.vue";
import OntologyTemplateDrawer from "~/components/subject/OntologyTemplateDrawer.vue";
import { tableRelationLabel } from "~/components/subject/conceptGraphLogic";
import { useConcepts } from "~/components/subject/useConcepts";
import Empty from "~/components/ui/empty/Empty.vue";
import EmptyDescription from "~/components/ui/empty/EmptyDescription.vue";
import EmptyHeader from "~/components/ui/empty/EmptyHeader.vue";
import { Skeleton } from "~/components/ui/skeleton";
import { confirm } from "~/composables/confirm";

defineOptions({ inheritAttrs: false });
const props = defineProps<{ subjectId: string }>();
const emit = defineEmits<{ refresh: [] }>();
const { t } = useI18n();
const route = useRoute();
const desktop = useMediaQuery("(min-width: 1024px)");
const client = useQueryClient();
const conceptsQuery = useConcepts(() => props.subjectId);
const relationsQuery = useQuery({
  queryKey: () => ontologyKeys.relations(props.subjectId),
  queryFn: ({ queryKey: [, subject], signal }) =>
    allPages((page) => listConceptRelations(subject, page, 100, signal)),
  staleTime: 0,
});
const tablesQuery = useQuery({
  queryKey: () => ontologyKeys.tables(props.subjectId),
  queryFn: ({ queryKey: [, subject], signal }) =>
    allPages((page) => getSubjectTables(subject, page, 100, undefined, signal)),
  staleTime: 0,
});
const joinsQuery = useQuery({
  queryKey: () => ontologyKeys.joins(props.subjectId),
  queryFn: ({ queryKey: [, subject], signal }) =>
    allPages((page) => listTableRelations(subject, page, 100, signal)),
  staleTime: 0,
});
const queries = [conceptsQuery, relationsQuery, tablesQuery, joinsQuery];
const concepts = computed(() => conceptsQuery.data.value ?? []);
const relations = computed(() => relationsQuery.data.value ?? []);
const tables = computed(() => tablesQuery.data.value ?? []);
const tableRelations = computed(() => joinsQuery.data.value ?? []);
const selected = ref("");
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
}>();
const active = computed(() => concepts.value.find(({ id }) => id === selected.value));
const columnsQuery = useQuery({
  queryKey: () => relationColumnKeys.table(props.subjectId, active.value?.table_id ?? ""),
  queryFn: ({ queryKey: [, subjectId, tableId], signal }) =>
    listRelationColumns(subjectId, tableId, signal),
  enabled: () => view.value === "detail" && Boolean(active.value?.table_id),
});
function missingColumn(column: string) {
  const current = columnsQuery.data.value;
  return current !== undefined && !current.some(({ name }) => name === column);
}
const conceptFacts = computed<InfoListItem[]>(() => {
  const item = active.value;
  if (!item) return [];
  return [
    { key: "code", label: t("ontology.code"), value: item.code, mono: true, copyable: true },
    {
      key: "mapped-table",
      label: t("ontology.mappedTable"),
      value: tableName(item.table_id),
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

watch(
  () => props.subjectId,
  () => {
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
}
function graphFocus(id: string) {
  selected.value = id;
  focus.value = id;
}
function tableName(id: string) {
  const item = tables.value.find((table) => table.id === id);
  return item ? [item.schema, item.name].filter(Boolean).join(".") : id;
}
function physicalRelationName(id: string) {
  const item = relationById.value.get(id);
  return item ? tableRelationLabel(item) : id;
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
    ElMessage.success(t("common.deleteSuccess"));
    void refresh(subjectId);
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  }
}
</script>

<template>
  <div class="ontology-workbench" :class="{ 'concepts-detail-view': view === 'detail' }">
    <PageSection :title="t('ontology.title')">
      <template #actions>
        <el-button
          :icon="RefreshCw"
          :loading="loading"
          :aria-label="t('common.refresh')"
          :title="t('common.refresh')"
          @click="refresh()"
        />
        <el-button
          :icon="Plus"
          :disabled="loading || failed || (createMode === 'relation' && !tableRelations.length)"
          @click="drawer = { mode: createMode }"
          >{{ createLabel }}</el-button
        >
        <el-button :disabled="loading || failed" @click="templateImportOpen = true">
          {{ t("ontology.template.title") }}
        </el-button>
      </template>
    </PageSection>

    <div class="ontology-body">
      <div v-if="failed" role="status" class="text-[var(--ink-secondary)]">
        {{ t("ontology.loadFailed") }}
      </div>
      <div v-if="loading && !concepts.length" class="flex flex-col gap-3" aria-busy="true">
        <Skeleton v-for="row in 4" :key="row" class="h-4 w-full" />
      </div>
      <Empty v-else-if="!concepts.length" class="py-6">
        <EmptyHeader>
          <EmptyDescription>{{ t("ontology.empty") }}</EmptyDescription>
        </EmptyHeader>
      </Empty>

      <template v-else>
        <div class="flex flex-wrap items-center justify-between gap-2">
          <SegmentedTabs
            v-model="view"
            :tabs="tabs"
            class="concept-view-tabs"
            :aria-label="t('ontology.title')"
          />
          <div v-if="view === 'graph' && desktop && focus" class="flex items-center gap-2">
            <el-button link @click="focus = ''">{{ t("ontology.resetFocus") }}</el-button>
            <el-button link type="primary" @click="choose(focus)">{{
              t("ontology.openDetail")
            }}</el-button>
          </div>
        </div>

        <ConceptGraph
          v-if="view === 'graph' && desktop"
          :concepts="concepts"
          :relations="relations"
          :focus="focus"
          @focus="graphFocus"
        />
        <WorkspaceColumns
          v-else
          class="concept-panes"
          :columns="
            view === 'detail' ? ['var(--object-list-track)', 'minmax(0, 1fr)'] : ['minmax(0, 1fr)']
          "
          :collapse="680"
          gap="16"
        >
          <nav v-if="view === 'detail'" :aria-label="t('ontology.title')" class="min-w-0">
            <div class="concept-tree">
              <el-input
                v-model="search"
                clearable
                :placeholder="t('ontology.filter')"
                :aria-label="t('ontology.filter')"
              />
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
            </div>
            <label class="concept-picker gap-2">
              {{ t("ontology.title") }}
              <select
                :value="selected"
                class="concept-select"
                @change="choose(($event.target as HTMLSelectElement).value)"
              >
                <option v-for="item in concepts" :key="item.id" :value="item.id">
                  {{ item.name }}
                </option>
              </select>
            </label>
          </nav>

          <div v-if="active || view === 'graph'" class="concept-description">
            <PageSection
              v-if="view === 'detail' && active"
              :level="3"
              :title="active.name"
              class="concept-detail"
            >
              <template #actions>
                <el-button
                  link
                  type="primary"
                  @click="drawer = { mode: 'concept', concept: active }"
                >
                  {{ t("common.edit") }}
                </el-button>
                <el-button link type="danger" @click="remove('concept', active.id)">
                  {{ t("common.delete") }}
                </el-button>
              </template>
              <p class="mb-4 whitespace-pre-wrap break-words">
                {{ active.definition }}
              </p>
              <InfoList :items="conceptFacts">
                <template #primary-key="{ item }">
                  <span class="concept-column">
                    <code class="break-all text-xs">{{ item.value }}</code>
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
                    <code class="break-all text-xs">{{ item.value }}</code>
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
                    <el-tag
                      v-for="synonym in active.synonyms"
                      :key="synonym"
                      class="semantic-alias-tag max-w-full"
                      :title="synonym"
                      >{{ synonym }}</el-tag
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
                <li v-for="item in shownRelations" :key="item.id" class="entity-row py-3">
                  <div class="min-w-0 space-y-1">
                    <div class="flex flex-wrap items-center gap-2">
                      <strong class="entity-text">{{ item.name }}</strong>
                      <StatusBadge>{{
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
                  </div>
                  <div class="entity-actions">
                    <el-button
                      link
                      type="primary"
                      @click="drawer = { mode: 'relation', relation: item }"
                      >{{ t("common.edit") }}</el-button
                    >
                    <el-button link type="danger" @click="remove('relation', item.id)">{{
                      t("common.delete")
                    }}</el-button>
                  </div>
                </li>
              </ul>
            </PageSection>
          </div>
        </WorkspaceColumns>
      </template>
    </div>

    <OntologyTemplateDrawer
      v-model:open="templateImportOpen"
      :subject-id="subjectId"
      @imported="refresh()"
    />
    <OntologyEditorDrawer
      v-if="drawer"
      :subject-id="subjectId"
      :mode="drawer.mode"
      :concept="drawer.concept"
      :relation="drawer.relation"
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

.concept-panes {
  border-block: 1px solid var(--stroke-default);
  background: var(--surface-default);
}

.concept-description,
.concept-panes nav {
  min-inline-size: 0;
  padding: 12px;
}

.concept-items {
  margin-block-start: 8px;
}

@container (width >= 680px) {
  .concepts-detail-view .concept-panes {
    flex: 1 1 auto;
    min-block-size: 0;
  }

  .concepts-detail-view :deep(.workspace-columns-grid) {
    block-size: 100%;
    grid-template-rows: minmax(0, 1fr);
    align-items: stretch;
    column-gap: 0;
  }

  .concept-panes nav {
    border-inline-end: 1px solid var(--stroke-default);
    min-height: 0;
  }

  .concept-panes .concept-tree {
    display: flex;
    block-size: 100%;
    flex-direction: column;
  }

  .concept-items,
  .concept-description {
    overflow: auto;
    overscroll-behavior: contain;
  }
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
.concept-tree {
  display: none;
}
.concept-picker {
  display: grid;
}
.entity-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: start;
  gap: 8px;
}
.entity-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}
.entity-actions :deep(.ep-button) {
  margin-inline: 0;
}
.entity-text,
.concept-link {
  overflow-wrap: anywhere;
  min-width: 0;
}
@container (width < 380px) {
  .ontology-workbench :deep(.page-section-actions .ep-button) {
    min-height: 36px;
  }
  .entity-row {
    grid-template-columns: minmax(0, 1fr);
  }
  .entity-actions {
    justify-content: flex-end;
  }
}
@container (width >= 680px) {
  .concept-tree {
    display: block;
  }
  .concept-picker {
    display: none;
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
  color: var(--ep-color-primary);
}
.concept-link:hover {
  text-decoration: underline;
}
.concept-select {
  width: 100%;
  min-width: 0;
  padding: 8px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-default);
  color: var(--ink-primary);
}
</style>
