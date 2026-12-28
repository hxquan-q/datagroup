<script setup lang="ts">
import { Textarea } from "~/components/ui/textarea";
import {
  Select,
  SelectTrigger,
  SelectValue,
  SelectItem,
  SelectContent,
} from "~/components/ui/select";
import { Input } from "~/components/ui/input";
import { TagsInput } from "~/components/ui/tags-input";
import { Button } from "~/components/ui/button";
import { Info, LoaderCircle } from "@lucide/vue";
import { computed, ref, watch } from "vue";
import { useQuery } from "@tanstack/vue-query";
import { useI18n } from "vue-i18n";
import {
  Sheet,
  SheetContent,
  SheetTitle,
  SheetDescription,
  SheetHeader,
  SheetFooter,
} from "~/components/ui/sheet";
import type { FormInstance, FormRules } from "element-plus";
import { useLeaveGuard } from "~/composables/useWorkspaceRoute";
import { notifyError } from "~/api/http";
import {
  cardinalities,
  saveConcept,
  saveConceptRelation,
  type Concept,
  type ConceptInput,
  type ConceptRelation,
  type ConceptRelationInput,
} from "~/api/ontology";
import { listRelationColumns, type TableRelationVO } from "~/api/table-relation";
import { relationColumnKeys } from "~/api/query-keys";
import type { TableInfoVO } from "~/api/subject";
import { conceptCandidate, primaryKeyCandidate } from "./ontologyCandidates";
import { matchingTableRelations, tableRelationLabel } from "./conceptGraphLogic";
import { qualifiedTableName } from "~/utils/table-name";

const props = defineProps<{
  subjectId: string;
  mode: "concept" | "relation";
  concepts: Concept[];
  relations: ConceptRelation[];
  tableRelations: TableRelationVO[];
  tables: TableInfoVO[];
  concept?: Concept;
  relation?: ConceptRelation;
  initialFrom?: string;
  candidateTable?: TableInfoVO;
  candidateJoin?: ConceptRelationInput;
}>();
const emit = defineEmits<{ close: []; saved: [id: string, conceptId: string] }>();
const { t } = useI18n();
const concept = ref<ConceptInput>({
  code: props.concept?.code ?? "",
  name: props.concept?.name ?? "",
  definition: props.concept?.definition ?? "",
  synonyms: [...(props.concept?.synonyms ?? [])],
  table_id: props.concept?.table_id ?? "",
  primary_key_column: props.concept?.primary_key_column ?? "",
  display_column: props.concept?.display_column ?? "",
  ...(props.candidateTable ? conceptCandidate(props.candidateTable) : {}),
});
const relation = ref<ConceptRelationInput>({
  name: props.relation?.name ?? "",
  definition: props.relation?.definition ?? "",
  from_concept_id: props.relation?.from_concept_id ?? props.initialFrom ?? "",
  to_concept_id: props.relation?.to_concept_id ?? "",
  cardinality: props.relation?.cardinality ?? "ONE_TO_MANY",
  table_relation_id: props.relation?.table_relation_id ?? "",
  ...props.candidateJoin,
});
const entity = computed(() => (props.mode === "concept" ? concept.value : relation.value));
const initial = ref({
  ...entity.value,
  ...(props.mode === "concept" ? { synonyms: [...concept.value.synonyms] } : {}),
});
const dirty = computed(() => JSON.stringify(entity.value) !== JSON.stringify(initial.value));
const confirmDiscard = useLeaveGuard(dirty);
const editing = computed(() => Boolean(props.concept || props.relation));
const title = computed(() =>
  t(
    props.mode === "concept"
      ? editing.value
        ? "ontology.editConcept"
        : "ontology.addConcept"
      : editing.value
        ? "ontology.editRelation"
        : "ontology.addRelation",
  ),
);
const columnsQuery = useQuery({
  queryKey: () => relationColumnKeys.table(props.subjectId, concept.value.table_id),
  queryFn: ({ queryKey: [, subjectId, tableId], signal }) =>
    listRelationColumns(subjectId, tableId, signal),
  enabled: () =>
    props.mode === "concept" && props.tables.some(({ id }) => id === concept.value.table_id),
  meta: { inlineError: true },
});
const columns = computed(() => columnsQuery.data.value ?? []);
/** Subject tables, led by the stored table when it is no longer among them. */
const tableOptions = computed(() => {
  const options = props.tables.map((table) => ({
    value: table.id,
    label: qualifiedTableName(table),
  }));
  const stored = props.concept?.table_id;
  if (stored && !options.some(({ value }) => value === stored))
    options.unshift({ value: stored, label: t("ontology.unlistedTable") });
  return options;
});
/** Loaded columns of the mapped table, led by `stored` when it is no longer among them. */
function columnOptions(stored?: string | null) {
  const options = columns.value.map(({ name }) => ({ value: name, label: name }));
  if (stored && columnsQuery.data.value && !options.some(({ value }) => value === stored))
    options.unshift({ value: stored, label: t("ontology.unlisted", { name: stored }) });
  return options;
}
const declaredKeys = computed(() =>
  columns.value.filter((column) => column.primary_key).map((column) => column.name),
);
const candidateKey = computed(() => primaryKeyCandidate(columns.value));
const reviewingTable = computed(() =>
  Boolean(props.candidateTable && props.candidateTable.id === concept.value.table_id),
);
const candidateJoinEvidence = computed(() => {
  const join = props.tableRelations.find(
    (item) => item.id === props.candidateJoin?.table_relation_id,
  );
  return join && tableRelationLabel(join, props.tables);
});
watch(
  () => reviewingTable.value && candidateKey.value,
  (key) => {
    if (key && !concept.value.primary_key_column) {
      concept.value.primary_key_column = key;
      if ("primary_key_column" in initial.value) initial.value.primary_key_column = key;
    }
  },
  { immediate: true },
);
const columnsLoading = columnsQuery.isFetching;
const saving = ref(false);
const form = ref<FormInstance>();
const joins = computed(() =>
  matchingTableRelations(
    props.concepts,
    props.tableRelations,
    relation.value.from_concept_id,
    relation.value.to_concept_id,
  ),
);
const mappingLocked = computed(
  () =>
    props.concept &&
    props.relations.some(
      (link) =>
        link.from_concept_id === props.concept?.id || link.to_concept_id === props.concept?.id,
    ),
);
const required = { required: true, message: t("ontology.required"), trigger: ["blur", "change"] };
function matches(
  values: () => string[],
  optional = false,
  message = t("ontology.invalidReference"),
) {
  return {
    trigger: "change",
    validator: (_rule: unknown, value: string, callback: (error?: Error) => void) => {
      if ((!value && optional) || values().includes(value)) {
        callback();
      } else {
        callback(new Error(message));
      }
    },
  };
}
const columnNames = () => columns.value.map(({ name }) => name);
const conceptRules: FormRules<ConceptInput> = {
  code: [
    required,
    { pattern: /^[a-z][a-z0-9_]{0,127}$/, message: t("ontology.codeRule"), trigger: "blur" },
  ],
  name: [required],
  definition: [required],
  table_id: [
    required,
    matches(() => props.tables.map(({ id }) => id), false, t("ontology.tableUnavailable")),
  ],
  primary_key_column: [required, matches(columnNames, false, t("ontology.columnUnavailable"))],
  display_column: [matches(columnNames, true, t("ontology.columnUnavailable"))],
  synonyms: [
    {
      trigger: "change",
      validator: (_rule, value: string[], callback) => {
        if (value.length <= 100 && value.every((item) => item.trim() && item.length <= 128))
          callback();
        else callback(new Error(t("ontology.synonymRule")));
      },
    },
  ],
};
const conceptIds = () => props.concepts.map(({ id }) => id);
const relationRules: FormRules<ConceptRelationInput> = {
  name: [required],
  definition: [required],
  from_concept_id: [required, matches(conceptIds)],
  to_concept_id: [required, matches(conceptIds)],
  cardinality: [required],
  table_relation_id: [required, matches(() => joins.value.map(({ id }) => id))],
};

watch(
  () => concept.value.table_id,
  () => {
    concept.value.primary_key_column = "";
    concept.value.display_column = "";
    form.value?.clearValidate(["primary_key_column", "display_column"]);
  },
  { flush: "sync" },
);

function resetJoin() {
  if (!joins.value.some(({ id }) => id === relation.value.table_relation_id)) {
    relation.value.table_relation_id = "";
    form.value?.clearValidate("table_relation_id");
  }
}

async function submit() {
  if (
    saving.value ||
    columnsLoading.value ||
    columnsQuery.isError.value ||
    !(await form.value?.validate().catch(() => false))
  )
    return;
  saving.value = true;
  try {
    if (props.mode === "concept") {
      const result = await saveConcept(
        props.subjectId,
        {
          ...concept.value,
          display_column: concept.value.display_column || null,
        },
        props.concept?.id,
      );
      emit("saved", result.id, result.id);
    } else {
      const result = await saveConceptRelation(props.subjectId, relation.value, props.relation?.id);
      emit("saved", result.id, relation.value.from_concept_id);
    }
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    saving.value = false;
  }
}
async function close() {
  if (!saving.value && (await confirmDiscard())) emit("close");
}
</script>

<template>
  <Sheet :open="true" @update:open="!$event && close()">
    <SheetContent class="max-w-[536px]">
      <SheetHeader class="shrink-0 border-b border-border pb-4">
        <SheetTitle>{{ title }}</SheetTitle><SheetDescription>
          {{ t(mode === "concept" ? "ontology.conceptHint" : "ontology.relationHint") }}
        </SheetDescription>
        <p v-if="reviewingTable && candidateTable" class="mt-2 text-sm">
          {{
            t("ontology.tableEvidence", {
              table: qualifiedTableName(candidateTable),
            })
          }}
          <span v-if="!columnsLoading && !columnsQuery.isError.value">{{
            candidateKey
              ? t("ontology.keyEvidence", { key: candidateKey })
              : declaredKeys.length > 1
                ? t("ontology.compositeKey", { keys: declaredKeys.join(", ") })
                : t("ontology.keyUnresolved")
          }}</span>
        </p>
        <p v-if="candidateJoinEvidence" class="mt-2 text-sm">
          {{ t("ontology.joinEvidence", { join: candidateJoinEvidence }) }}
        </p>
      </SheetHeader>
      <el-form
        v-if="mode === 'concept'"
        ref="form"
        :model="concept"
        :rules="conceptRules"
        :disabled="saving"
        label-position="top"
        class="min-h-0 min-w-0 flex-1 overflow-y-auto px-4 py-4 sm:px-6 sm:py-5"
        @submit.prevent="submit"
      >
        <el-form-item :label="t('common.name')" prop="name"
          ><Input v-model="concept.name" maxlength="64"
        /></el-form-item>
        <el-form-item :label="t('ontology.code')" prop="code"
          ><Input v-model="concept.code" maxlength="128"
        /></el-form-item>
        <el-form-item :label="t('ontology.definition')" prop="definition"
          ><Textarea v-model="concept.definition" :rows="3" maxlength="1024"
        /></el-form-item>
        <el-form-item :label="t('ontology.synonyms')" prop="synonyms"
          ><TagsInput v-model="concept.synonyms" class="w-full"
        /></el-form-item>
        <el-form-item :label="t('ontology.mappedTable')" prop="table_id">
          <el-select
            v-model="concept.table_id"
            :teleported="false"
            filterable
            :disabled="Boolean(mappingLocked)"
            class="w-full"
          >
            <el-option
              v-for="item in tableOptions"
              :key="item.value"
              :label="item.label"
              :value="item.value"
            />
          </el-select>
          <span v-if="mappingLocked" class="text-xs text-[var(--ink-secondary)]">{{
            t("ontology.mappingLocked")
          }}</span>
        </el-form-item>
        <div class="grid gap-x-4 sm:grid-cols-2">
          <el-form-item :label="t('ontology.primaryKey')" prop="primary_key_column">
            <el-select
              v-model="concept.primary_key_column"
              :teleported="false"
              :loading="columnsLoading"
              :disabled="!concept.table_id"
              filterable
              class="w-full"
            >
              <el-option
                v-for="item in columnOptions(concept.primary_key_column)"
                :key="item.value"
                :label="item.label"
                :value="item.value"
              />
            </el-select>
            <span
              v-if="columnsQuery.isError.value && !columnsLoading"
              role="alert"
              class="text-xs text-[var(--ink-secondary)]"
              >{{ t("ontology.columnsLoadFailed") }}
              <Button type="button" variant="link" @click="columnsQuery.refetch()">{{
                t("ontology.retry")
              }}</Button></span
            >
          </el-form-item>
          <el-form-item :label="t('ontology.displayColumn')" prop="display_column">
            <el-select
              v-model="concept.display_column"
              :teleported="false"
              :loading="columnsLoading"
              :disabled="!concept.table_id"
              clearable
              :value-on-clear="''"
              filterable
              class="w-full"
            >
              <el-option
                v-for="item in columnOptions(concept.display_column)"
                :key="item.value"
                :label="item.label"
                :value="item.value"
              />
            </el-select>
          </el-form-item>
        </div>
      </el-form>
      <el-form
        v-else
        ref="form"
        :model="relation"
        :rules="relationRules"
        :disabled="saving"
        label-position="top"
        class="min-h-0 min-w-0 flex-1 overflow-y-auto px-4 py-4 sm:px-6 sm:py-5"
        @submit.prevent="submit"
      >
        <el-form-item :label="t('common.name')" prop="name"
          ><Input v-model="relation.name" maxlength="64"
        /></el-form-item>
        <div class="grid gap-x-4 sm:grid-cols-2">
          <el-form-item :label="t('ontology.from')" prop="from_concept_id">
            <el-select
              v-model="relation.from_concept_id"
              :teleported="false"
              filterable
              class="w-full"
              @change="resetJoin"
            >
              <el-option
                v-for="item in concepts"
                :key="item.id"
                :label="`${item.name} (${item.code})`"
                :value="item.id"
              />
            </el-select>
          </el-form-item>
          <el-form-item :label="t('ontology.to')" prop="to_concept_id">
            <el-select
              v-model="relation.to_concept_id"
              :teleported="false"
              filterable
              class="w-full"
              @change="resetJoin"
            >
              <el-option
                v-for="item in concepts"
                :key="item.id"
                :label="`${item.name} (${item.code})`"
                :value="item.id"
              />
            </el-select>
          </el-form-item>
        </div>
        <el-form-item :label="t('ontology.cardinality')" prop="cardinality">
          <Select v-model="relation.cardinality"
            ><SelectTrigger class="w-full"><SelectValue /></SelectTrigger
            ><SelectContent
              ><SelectItem v-for="item in cardinalities" :key="item" :value="item">{{
                t(`ontology.cardinalities.${item}`)
              }}</SelectItem></SelectContent
            ></Select
          >
        </el-form-item>
        <el-form-item :label="t('ontology.physicalRelation')" prop="table_relation_id">
          <el-select
            v-model="relation.table_relation_id"
            :teleported="false"
            filterable
            class="w-full"
          >
            <el-option
              v-for="item in joins"
              :key="item.id"
              :label="tableRelationLabel(item, tables)"
              :value="item.id"
            />
          </el-select>
          <span
            v-if="relation.from_concept_id && relation.to_concept_id && !joins.length"
            class="text-xs text-[var(--ink-secondary)]"
          >
            {{ t("ontology.noMatchingJoin") }}
          </span>
        </el-form-item>
        <el-form-item :label="t('ontology.definition')" prop="definition"
          ><Textarea v-model="relation.definition" :rows="3" maxlength="1024"
        /></el-form-item>
      </el-form>
      <SheetFooter class="drawer-footer shrink-0 flex-row flex-wrap items-center justify-end">
        <span
          v-if="dirty"
          class="mr-auto max-sm:w-full flex min-w-0 items-center gap-1 text-xs text-[var(--ep-color-warning)]"
        >
          <Info :size="14" aria-hidden="true" />{{ t("common.unsavedChanges") }}
        </span>
        <Button type="button" variant="outline" :disabled="saving" @click="close">{{
          t("common.cancel")
        }}</Button>
        <Button
          type="button"
          :disabled="
            saving ||
            (!dirty && !candidateTable && !candidateJoin) ||
            columnsLoading ||
            columnsQuery.isError.value
          "
          @click="submit"
          ><LoaderCircle
            v-if="saving"
            class="animate-spin motion-reduce:animate-none"
            aria-hidden="true"
          />{{ t("common.save") }}</Button
        >
      </SheetFooter>
    </SheetContent>
  </Sheet>
</template>
