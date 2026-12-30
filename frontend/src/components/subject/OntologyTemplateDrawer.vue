<script setup lang="ts">
import SearchSelect from "~/components/common/SearchSelect.vue";
import { Button } from "~/components/ui/button";
import { LoaderCircle } from "@lucide/vue";
import { computed, ref, watch } from "vue";
import { useQueryClient } from "@tanstack/vue-query";
import { useI18n } from "vue-i18n";
import { Sheet, SheetContent, SheetTitle, SheetHeader, SheetFooter } from "~/components/ui/sheet";

import { notifyError } from "~/api/http";
import {
  importOntologyTemplate,
  listOntologyTemplates,
  previewOntologyTemplate,
  type OntologyTemplateImportResult,
  type OntologyTemplateInfo,
  type OntologyTemplatePreview,
  type OntologyTemplateRelationItem,
} from "~/api/ontology";
import { ontologyKeys } from "~/api/query-keys";
import type { StatusTone } from "~/components/common/StatusBadge.vue";
import Empty from "~/components/ui/empty/Empty.vue";
import EmptyDescription from "~/components/ui/empty/EmptyDescription.vue";
import EmptyHeader from "~/components/ui/empty/EmptyHeader.vue";
import { qualifiedTableName } from "~/utils/table-name";
import { cardinalitySymbols } from "./conceptGraphLogic";

defineOptions({ inheritAttrs: false });
const props = defineProps<{ subjectId: string; open: boolean }>();
const emit = defineEmits<{ "update:open": [value: boolean]; imported: [] }>();
const { t } = useI18n();
const client = useQueryClient();

const templates = ref<OntologyTemplateInfo[]>([]);
const loadingTemplates = ref(false);
const selectedKey = ref("");
const preview = ref<OntologyTemplatePreview>();
const loadingPreview = ref(false);
const importing = ref(false);
const result = ref<OntologyTemplateImportResult>();
const conceptTables = ref<Record<string, string>>({});
const relationJoins = ref<Record<string, string>>({});

const step = computed(() => (result.value ? "done" : preview.value ? "preview" : "pick"));

function relationKey(item: OntologyTemplateRelationItem) {
  return JSON.stringify([item.from_code, item.to_code, item.name]);
}

const statusTones: Record<string, StatusTone> = {
  READY: "success",
  EXISTING: "neutral",
  AMBIGUOUS_TABLE: "warning",
  AMBIGUOUS_TABLE_RELATION: "warning",
  MISSING_TABLE: "danger",
  MISSING_TABLE_RELATION: "danger",
  COLUMN_MISSING: "danger",
  BLOCKED: "neutral",
};
const statusTone = (status: string): StatusTone => statusTones[status] ?? "neutral";

watch(
  () => props.open,
  async (open) => {
    if (!open) return;
    result.value = undefined;
    preview.value = undefined;
    selectedKey.value = "";
    loadingTemplates.value = true;
    try {
      templates.value = await listOntologyTemplates(props.subjectId);
    } catch (error) {
      notifyError(error, t("common.operationFailed"));
    } finally {
      loadingTemplates.value = false;
    }
  },
);

async function loadPreview() {
  if (!selectedKey.value) return;
  loadingPreview.value = true;
  try {
    preview.value = await previewOntologyTemplate(props.subjectId, selectedKey.value);
    conceptTables.value = Object.fromEntries(
      preview.value.concepts
        .filter((item) => item.table_id && item.candidates.length)
        .map((item) => [item.code, item.table_id as string]),
    );
    relationJoins.value = Object.fromEntries(
      preview.value.relations
        .filter((item) => item.table_relation_id)
        .map((item) => [relationKey(item), item.table_relation_id as string]),
    );
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    loadingPreview.value = false;
  }
}

function clearRelatedJoins(code: string) {
  for (const item of preview.value?.relations ?? []) {
    if (item.from_code === code || item.to_code === code)
      delete relationJoins.value[relationKey(item)];
  }
}

const conceptRows = computed(() =>
  (preview.value?.concepts ?? []).map((item) => {
    let status = item.status;
    if (status !== "EXISTING" && conceptTables.value[item.code]) status = "READY";
    else if (status === "READY") status = "";
    const options = item.candidates.map((table) => ({
      value: table.table_id,
      label: qualifiedTableName(table),
    }));
    const table = qualifiedTableName({ name: item.table_name, schema: item.schema });
    return { ...item, status, options, table };
  }),
);

const relationRows = computed(() =>
  (preview.value?.relations ?? []).map((item) => {
    const key = relationKey(item);
    const from = conceptTables.value[item.from_code];
    const to = conceptTables.value[item.to_code];
    const options = item.candidates
      .filter(
        (join) =>
          item.status === "EXISTING" ||
          (join.fact_table_id === from && join.dimension_table_id === to) ||
          (join.fact_table_id === to && join.dimension_table_id === from),
      )
      .map((join) => {
        const fact = qualifiedTableName({ schema: join.fact_schema, name: join.fact_table_name });
        const dimension = qualifiedTableName({
          schema: join.dimension_schema,
          name: join.dimension_table_name,
        });
        return {
          value: join.id,
          label: join.name,
          description: `${fact}.${join.fact_column} → ${dimension}.${join.dimension_column}`,
        };
      });
    const choice = relationJoins.value[key];
    const selected =
      choice === undefined && options.length === 1
        ? options[0]
        : options.find((option) => option.value === choice);
    let status = item.status;
    if (status !== "EXISTING") {
      if (!from || !to) status = "BLOCKED";
      else if (!options.length) status = "MISSING_TABLE_RELATION";
      else if (selected) status = "READY";
      else status = options.length > 1 ? "AMBIGUOUS_TABLE_RELATION" : "";
    }
    return { ...item, key, status, options, selected };
  }),
);

const importCount = computed(
  () =>
    [...conceptRows.value, ...relationRows.value].filter((item) => item.status === "READY").length,
);

async function submit() {
  if (!preview.value) return;
  importing.value = true;
  try {
    result.value = await importOntologyTemplate(props.subjectId, preview.value.key, {
      concepts: conceptRows.value.map((item) => ({
        code: item.code,
        table_id: item.status === "READY" ? conceptTables.value[item.code] : null,
      })),
      relations: relationRows.value.map((item) => ({
        from_code: item.from_code,
        to_code: item.to_code,
        name: item.name,
        table_relation_id: item.status === "READY" ? item.selected!.value : null,
      })),
    });
    await Promise.all(
      [ontologyKeys.concepts(props.subjectId), ontologyKeys.relations(props.subjectId)].map((key) =>
        client.invalidateQueries({ queryKey: key }),
      ),
    );
    emit("imported");
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    importing.value = false;
  }
}

function close() {
  emit("update:open", false);
}
</script>

<template>
  <Sheet :open="open" @update:open="(value) => !value && close()">
    <SheetContent :aria-describedby="undefined" class="max-w-[640px]">
      <SheetHeader class="shrink-0 border-b border-border pb-4">
        <SheetTitle>{{ t("ontology.template.title") }}</SheetTitle>
      </SheetHeader>

      <div class="min-h-0 min-w-0 flex-1 overflow-y-auto px-4 py-4 sm:px-6 sm:py-5">
        <template v-if="step === 'pick'">
          <div v-loading="loadingTemplates" class="grid gap-3">
            <button
              v-for="item in templates"
              :key="item.key"
              type="button"
              class="template-option cursor-pointer rounded-panel border border-[var(--stroke-default)] bg-[var(--surface-default)] p-4 text-left transition-colors hover:border-[var(--ep-color-primary)]"
              :aria-pressed="selectedKey === item.key"
              @click="selectedKey = item.key"
            >
              <div class="flex items-center justify-between gap-3">
                <span class="min-w-0 font-medium">{{ item.name }}</span>
              </div>
              <p class="mt-2 text-[var(--ink-secondary)]">{{ item.description }}</p>
              <p class="mt-2 flex gap-4 text-xs text-[var(--ink-secondary)]">
                <span>{{ t("ontology.template.concepts") }} {{ item.concept_count }}</span>
                <span>{{ t("ontology.template.relations") }} {{ item.relation_count }}</span>
              </p>
            </button>
            <Empty v-if="!loadingTemplates && !templates.length" class="py-6">
              <EmptyHeader>
                <EmptyDescription>{{ t("ontology.template.empty") }}</EmptyDescription>
              </EmptyHeader>
            </Empty>
          </div>
        </template>

        <template v-else-if="step === 'preview' && preview">
          <p class="mb-3 text-[var(--ink-secondary)]">{{ preview.name }}</p>
          <PageSection :level="3" :title="t('ontology.template.concepts')">
            <div class="divide-y divide-border">
              <div
                v-for="item in conceptRows"
                :key="item.code"
                role="group"
                :aria-label="item.name"
                class="py-3 first:pt-0 last:pb-0"
              >
                <div class="flex flex-wrap items-center justify-between gap-2">
                  <div class="flex min-w-0 flex-wrap items-baseline gap-x-2 wrap-anywhere">
                    <span class="font-medium">{{ item.name }}</span>
                    <span class="font-mono text-xs text-[var(--ink-secondary)]">{{
                      item.code
                    }}</span>
                  </div>
                  <StatusBadge v-if="item.status" :tone="statusTone(item.status)">
                    {{ t(`ontology.template.status.${item.status}`) }}
                  </StatusBadge>
                </div>
                <p
                  class="mt-1 flex flex-wrap gap-x-4 text-xs wrap-anywhere text-[var(--ink-secondary)]"
                >
                  <span v-if="item.status === 'EXISTING' && !item.table_id">
                    {{ t("ontology.unlistedTable") }}
                  </span>
                  <span v-else-if="item.status === 'EXISTING' || !conceptTables[item.code]">
                    {{ t("ontology.mappedTable") }} <code>{{ item.table }}</code>
                  </span>
                  <span
                    v-if="item.status === 'EXISTING' && item.table_id && !item.options.length"
                    class="text-[var(--status-warning)]"
                  >
                    {{ t("ontology.missingColumn") }}
                  </span>
                  <span
                    >{{ t("ontology.primaryKey") }} <code>{{ item.primary_key_column }}</code></span
                  >
                  <span v-if="item.display_column">
                    {{ t("ontology.displayColumn") }} <code>{{ item.display_column }}</code>
                  </span>
                </p>
                <SearchSelect
                  v-if="item.status !== 'EXISTING' && item.options.length"
                  v-model="conceptTables[item.code]"
                  class="mt-2 w-full"
                  clearable
                  :aria-label="item.name + ' ' + t('ontology.mappedTable')"
                  :placeholder="t('ontology.template.selectTable')"
                  :options="item.options"
                  @change="clearRelatedJoins(item.code)"
                />
              </div>
            </div>
          </PageSection>

          <PageSection :level="3" :title="t('ontology.template.relations')">
            <div class="divide-y divide-border">
              <div
                v-for="item in relationRows"
                :key="item.key"
                role="group"
                :aria-label="item.name"
                class="py-3 first:pt-0 last:pb-0"
              >
                <div class="flex flex-wrap items-center justify-between gap-2">
                  <div class="flex min-w-0 flex-wrap items-baseline gap-x-2 wrap-anywhere">
                    <span class="font-medium">{{ item.name }}</span>
                    <span class="font-mono text-xs text-[var(--ink-secondary)]">
                      {{ item.from_code }} → {{ item.to_code }}
                    </span>
                    <span class="text-xs text-[var(--ink-secondary)]">{{
                      cardinalitySymbols[item.cardinality]
                    }}</span>
                  </div>
                  <StatusBadge v-if="item.status" :tone="statusTone(item.status)">
                    {{ t(`ontology.template.status.${item.status}`) }}
                  </StatusBadge>
                </div>
                <template v-if="item.status === 'EXISTING'">
                  <ul
                    v-if="item.options.length"
                    class="mt-1 grid gap-1 font-mono text-xs wrap-anywhere text-[var(--ink-secondary)]"
                  >
                    <li v-for="option in item.options" :key="option.value">
                      {{ option.description }}
                    </li>
                  </ul>
                  <p v-else class="mt-1 text-xs text-[var(--status-warning)]">
                    {{ t("ontology.template.status.MISSING_TABLE_RELATION") }}
                  </p>
                </template>
                <SearchSelect
                  v-else-if="item.options.length"
                  :model-value="item.selected?.value ?? ''"
                  class="mt-2 w-full"
                  clearable
                  :aria-label="item.name + ' ' + t('ontology.physicalRelation')"
                  :placeholder="t('ontology.template.selectRelation')"
                  :options="item.options"
                  @update:model-value="relationJoins[item.key] = $event"
                />
                <p
                  v-if="item.status === 'READY' && item.selected"
                  class="mt-1 font-mono text-xs wrap-anywhere text-[var(--ink-secondary)]"
                >
                  {{ item.selected.description }}
                </p>
              </div>
            </div>
          </PageSection>
        </template>

        <template v-else-if="step === 'done' && result">
          <div class="grid gap-2">
            <div
              v-for="item in result.items"
              :key="`${item.kind}-${item.code}`"
              class="flex items-center justify-between gap-2 rounded-panel border border-[var(--stroke-default)] px-3 py-2"
            >
              <span class="flex min-w-0 items-baseline gap-2">
                <span class="shrink-0 text-xs text-[var(--ink-secondary)]">
                  {{ item.kind === "CONCEPT" ? t("ontology.concept") : t("ontology.relation") }}
                </span>
                <span class="truncate" :title="item.name">{{ item.name }}</span>
              </span>
              <StatusBadge
                :tone="
                  item.status === 'CREATED'
                    ? 'success'
                    : item.status === 'FAILED'
                      ? 'danger'
                      : 'neutral'
                "
              >
                {{ t(`ontology.template.result.${item.status}`) }}
              </StatusBadge>
            </div>
          </div>
          <p
            v-if="result.items.some((item) => item.message)"
            class="mt-3 text-xs text-[var(--ink-secondary)]"
          >
            {{
              result.items
                .filter((item) => item.message)
                .map((item) => item.message)
                .join("；")
            }}
          </p>
        </template>
      </div>

      <SheetFooter class="drawer-footer shrink-0 flex-row flex-wrap items-center justify-end">
        <template v-if="step === 'pick'">
          <span />
          <Button type="button" variant="outline" @click="close">{{ t("common.cancel") }}</Button>
          <Button type="button" :disabled="loadingPreview || !selectedKey" @click="loadPreview"
            ><LoaderCircle
              v-if="loadingPreview"
              class="animate-spin motion-reduce:animate-none"
              aria-hidden="true"
            />
            {{ t("ontology.template.preview") }}
          </Button>
        </template>
        <template v-else-if="step === 'preview'">
          <Button type="button" variant="ghost" @click="preview = undefined">{{
            t("ontology.template.back")
          }}</Button>
          <span />
          <Button type="button" :disabled="importing || !importCount" @click="submit"
            ><LoaderCircle
              v-if="importing"
              class="animate-spin motion-reduce:animate-none"
              aria-hidden="true"
            />
            {{ t("ontology.template.import", { count: importCount }) }}
          </Button>
        </template>
        <template v-else>
          <span />
          <Button type="button" @click="close">{{ t("common.close") }}</Button>
        </template>
      </SheetFooter>
    </SheetContent>
  </Sheet>
</template>

<style scoped>
.template-option[aria-pressed="true"] {
  border-color: var(--ep-color-primary);
}
.drawer-footer > :first-child:not(span) {
  margin-inline-end: auto;
}
</style>
