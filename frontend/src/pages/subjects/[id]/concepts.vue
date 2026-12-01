<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { useMediaQuery } from "@vueuse/core";
import { useRoute } from "vue-router";
import { useI18n } from "vue-i18n";
import { ElMessage, ElMessageBox } from "element-plus";
import { ArrowUpRight, Network, Plus, RefreshCw } from "@lucide/vue";
import { notifyError } from "~/api/http";
import {
  allPages,
  deleteConcept,
  deleteConceptRelation,
  listConceptRelations,
  listConcepts,
  type Concept,
  type ConceptRelation,
} from "~/api/ontology";
import { getSubjectTables, type TableInfoVO } from "~/api/subject";
import { listTableRelations, type TableRelationVO } from "~/api/table-relation";
import ConceptGraph from "~/components/subject/ConceptGraph.vue";
import OntologyEditorDrawer from "~/components/subject/OntologyEditorDrawer.vue";
import { tableRelationLabel } from "~/components/subject/conceptGraphLogic";

defineOptions({ inheritAttrs: false });
const props = defineProps<{ subjectId: string }>();
const { t } = useI18n();
const route = useRoute();
const desktop = useMediaQuery("(min-width: 768px)");
const concepts = ref<Concept[]>([]);
const relations = ref<ConceptRelation[]>([]);
const tables = ref<TableInfoVO[]>([]);
const tableRelations = ref<TableRelationVO[]>([]);
const selected = ref("");
const search = ref("");
const view = ref<"detail" | "graph">("detail");
const focus = ref("");
const revision = ref(0);
const loading = ref(true);
const failed = ref(false);
const drawer = ref<{
  mode: "concept" | "relation";
  concept?: Concept;
  relation?: ConceptRelation;
}>();
const active = computed(() => concepts.value.find(({ id }) => id === selected.value));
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
  [() => props.subjectId, revision],
  async ([id], previous, onCleanup) => {
    if (id !== previous?.[0]) {
      concepts.value = [];
      relations.value = [];
      tables.value = [];
      tableRelations.value = [];
      selected.value = "";
      focus.value = "";
      drawer.value = undefined;
    }
    const controller = new AbortController();
    onCleanup(() => controller.abort());
    const { signal } = controller;
    loading.value = true;
    failed.value = false;
    try {
      const [loadedConcepts, loadedRelations, loadedTables, loadedTableRelations] =
        await Promise.all([
          allPages((page) => listConcepts(id, page, 100, signal)),
          allPages((page) => listConceptRelations(id, page, 100, signal)),
          allPages((page) => getSubjectTables(id, page, 100, undefined, signal)),
          allPages((page) => listTableRelations(id, page, 100, signal)),
        ]);
      if (signal.aborted) return;
      concepts.value = loadedConcepts;
      relations.value = loadedRelations;
      tables.value = loadedTables;
      tableRelations.value = loadedTableRelations;
      if (!active.value) selected.value = loadedConcepts[0]?.id ?? "";
      if (focus.value && !conceptById.value.has(focus.value)) focus.value = "";
    } catch (error) {
      if (!signal.aborted) {
        failed.value = true;
        notifyError(error, t("common.loadFailed"));
      }
    } finally {
      if (!signal.aborted) loading.value = false;
    }
  },
  { immediate: true },
);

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
  revision.value += 1;
}
async function remove(kind: "concept" | "relation", id: string) {
  const confirm = await ElMessageBox.confirm(
    t(kind === "concept" ? "ontology.deleteConceptConfirm" : "ontology.deleteRelationConfirm"),
    t("common.delete"),
    { type: "warning" },
  ).then(
    () => true,
    () => false,
  );
  if (!confirm) return;
  try {
    await (kind === "concept" ? deleteConcept : deleteConceptRelation)(props.subjectId, id);
    ElMessage.success(t("common.deleteSuccess"));
    revision.value += 1;
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  }
}
</script>

<template>
  <section class="flex min-w-0 flex-col gap-4">
    <ConsoleToolbar>
      <div class="min-w-0">
        <h2 class="text-lg font-semibold">{{ t("ontology.title") }}</h2>
        <p class="mt-1 text-sm text-[var(--ink-secondary)]">{{ t("ontology.subtitle") }}</p>
      </div>
      <template #actions>
        <el-button :icon="RefreshCw" :loading="loading" @click="revision++">{{
          t("common.refresh")
        }}</el-button>
        <el-button
          type="primary"
          :icon="Plus"
          :disabled="loading || failed"
          @click="drawer = { mode: 'concept' }"
          >{{ t("ontology.addConcept") }}</el-button
        >
      </template>
    </ConsoleToolbar>

    <div v-if="failed" role="status" class="text-sm text-[var(--ink-secondary)]">
      {{ t("ontology.loadFailed") }}
    </div>
    <el-skeleton v-if="loading && !concepts.length" :rows="4" animated />
    <el-empty v-else-if="!concepts.length" :description="t('ontology.empty')" />

    <template v-else>
      <div class="flex flex-wrap items-center gap-3">
        <el-radio-group v-model="view" size="small" :aria-label="t('ontology.title')">
          <el-radio-button value="detail">{{ t("ontology.detail") }}</el-radio-button>
          <el-radio-button value="graph">{{
            t(desktop ? "ontology.graph" : "ontology.relations")
          }}</el-radio-button>
        </el-radio-group>
        <el-button v-if="view === 'graph' && desktop && focus" link @click="focus = ''">{{
          t("ontology.resetFocus")
        }}</el-button>
        <el-button
          v-if="view === 'graph' && desktop && focus"
          link
          type="primary"
          @click="choose(focus)"
          >{{ t("ontology.openDetail") }}</el-button
        >
      </div>

      <ConceptGraph
        v-if="view === 'graph' && desktop"
        :concepts="concepts"
        :relations="relations"
        :focus="focus"
        @focus="graphFocus"
      />
      <div v-else class="ontology-layout">
        <nav v-if="view === 'detail'" :aria-label="t('ontology.title')" class="min-w-0">
          <div class="hidden md:block">
            <el-input
              v-model="search"
              clearable
              :placeholder="t('ontology.filter')"
              :aria-label="t('ontology.filter')"
            />
            <ul v-if="visible.length" class="mt-2 max-h-96 overflow-auto">
              <li v-for="item in visible" :key="item.id">
                <button
                  type="button"
                  class="concept-item"
                  :aria-current="item.id === selected ? 'true' : undefined"
                  @click="choose(item.id)"
                >
                  <span class="truncate" :title="item.name">{{ item.name }}</span>
                  <code class="truncate text-xs text-[var(--ink-secondary)]">{{ item.code }}</code>
                </button>
              </li>
            </ul>
            <p v-else class="mt-3 text-sm text-[var(--ink-secondary)]">
              {{ t("subjectWorkbench.noMatches") }}
            </p>
          </div>
          <label class="grid gap-2 text-sm md:hidden">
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

        <div v-if="active || view === 'graph'" class="min-w-0">
          <template v-if="view === 'detail' && active">
            <div class="flex flex-wrap items-start justify-between gap-2">
              <div class="min-w-0">
                <h3 class="break-words text-lg font-semibold">{{ active.name }}</h3>
                <code class="break-all text-xs text-[var(--ink-secondary)]">{{ active.code }}</code>
              </div>
              <div class="flex flex-wrap gap-2">
                <el-button
                  link
                  type="primary"
                  @click="drawer = { mode: 'concept', concept: active }"
                  >{{ t("common.edit") }}</el-button
                >
                <el-button link type="danger" @click="remove('concept', active.id)">{{
                  t("common.delete")
                }}</el-button>
              </div>
            </div>
            <p class="mt-3 whitespace-pre-wrap break-words text-sm">{{ active.definition }}</p>
            <dl
              class="mt-4 grid gap-3 border-y border-[var(--stroke-default)] py-4 text-sm sm:grid-cols-2"
            >
              <div class="min-w-0">
                <dt>{{ t("ontology.mappedTable") }}</dt>
                <dd class="mt-1 break-all font-mono text-xs text-[var(--ink-secondary)]">
                  {{ tableName(active.table_id) }}
                </dd>
              </div>
              <div class="min-w-0">
                <dt>{{ t("ontology.primaryKey") }}</dt>
                <dd class="mt-1 break-all font-mono text-xs text-[var(--ink-secondary)]">
                  {{ active.primary_key_column }}
                </dd>
              </div>
              <div v-if="active.display_column" class="min-w-0">
                <dt>{{ t("ontology.displayColumn") }}</dt>
                <dd class="mt-1 break-all font-mono text-xs text-[var(--ink-secondary)]">
                  {{ active.display_column }}
                </dd>
              </div>
              <div class="min-w-0">
                <dt>{{ t("ontology.synonyms") }}</dt>
                <dd class="mt-1 flex flex-wrap gap-2">
                  <el-tag
                    v-for="synonym in active.synonyms"
                    :key="synonym"
                    effect="plain"
                    class="max-w-full truncate"
                    >{{ synonym }}</el-tag
                  >
                  <span
                    v-if="!active.synonyms.length"
                    class="text-xs text-[var(--ink-secondary)]"
                    >{{ t("ontology.none") }}</span
                  >
                </dd>
              </div>
            </dl>
          </template>

          <div class="mt-4 flex flex-wrap items-center justify-between gap-2">
            <h3 class="flex items-center gap-2 text-base font-semibold">
              <Network :size="16" />{{ t("ontology.relations") }}
            </h3>
            <el-button
              :icon="Plus"
              :disabled="!tableRelations.length"
              @click="drawer = { mode: 'relation' }"
              >{{ t("ontology.addRelation") }}</el-button
            >
          </div>
          <p v-if="!shownRelations.length" class="py-4 text-sm text-[var(--ink-secondary)]">
            {{ t(tableRelations.length ? "ontology.noRelations" : "ontology.noPhysicalRelations") }}
          </p>
          <ul v-else class="divide-y divide-[var(--stroke-default)]">
            <li
              v-for="item in shownRelations"
              :key="item.id"
              class="flex flex-wrap justify-between gap-2 py-3"
            >
              <div class="min-w-0 space-y-1">
                <div class="flex flex-wrap items-center gap-2">
                  <strong class="break-words text-sm">{{ item.name }}</strong>
                  <el-tag size="small" effect="plain">{{
                    t(`ontology.cardinalities.${item.cardinality}`)
                  }}</el-tag>
                </div>
                <div class="flex flex-wrap items-center gap-2 text-sm">
                  <button type="button" class="concept-link" @click="choose(item.from_concept_id)">
                    {{ conceptById.get(item.from_concept_id)?.name }}
                  </button>
                  <span aria-hidden="true">→</span>
                  <button type="button" class="concept-link" @click="choose(item.to_concept_id)">
                    {{ conceptById.get(item.to_concept_id)?.name }}
                  </button>
                </div>
                <p class="whitespace-pre-wrap break-words text-sm text-[var(--ink-secondary)]">
                  {{ item.definition }}
                </p>
                <RouterLink
                  class="concept-link inline-flex min-w-0 items-center gap-1 text-xs"
                  :to="{
                    path: `/subjects/${encodeURIComponent(subjectId)}/relations`,
                    query: { ...route.query, table_relation: item.table_relation_id },
                  }"
                >
                  <ArrowUpRight :size="14" class="shrink-0" /><span class="break-all font-mono">{{
                    physicalRelationName(item.table_relation_id)
                  }}</span>
                </RouterLink>
              </div>
              <div class="flex flex-wrap items-start gap-2">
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
        </div>
      </div>
    </template>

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
  </section>
</template>

<style scoped>
.ontology-layout {
  display: grid;
  gap: 24px;
  min-width: 0;
}
@media (min-width: 768px) {
  .ontology-layout {
    grid-template-columns: minmax(136px, 220px) minmax(0, 1fr);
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
.concept-item:hover,
.concept-item[aria-current="true"] {
  background: var(--surface-canvas);
}
.concept-item[aria-current="true"],
.concept-link {
  color: var(--brand-primary);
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
}
</style>
