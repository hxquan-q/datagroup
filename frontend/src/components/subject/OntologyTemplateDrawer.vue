<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { useQueryClient } from "@tanstack/vue-query";
import { useI18n } from "vue-i18n";
import {
  DialogContent,
  DialogDescription,
  DialogOverlay,
  DialogPortal,
  DialogRoot,
  DialogTitle,
} from "reka-ui";
import { X } from "@lucide/vue";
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
  return `${item.from_code}${item.to_code}${item.name}`;
}

const statusTag = (status: string): "success" | "info" | "warning" | "danger" =>
  (
    ({
      READY: "success",
      EXISTING: "info",
      AMBIGUOUS_TABLE: "warning",
      AMBIGUOUS_TABLE_RELATION: "warning",
      MISSING_TABLE: "danger",
      MISSING_TABLE_RELATION: "danger",
      COLUMN_MISSING: "danger",
      BLOCKED: "info",
    }) as const
  )[status] ?? "info";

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
        .filter((item) => item.table_id)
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

const importableConcepts = computed(() =>
  (preview.value?.concepts ?? []).filter(
    (item) => item.status !== "EXISTING" && conceptTables.value[item.code],
  ),
);
const importableRelations = computed(() =>
  (preview.value?.relations ?? []).filter(
    (item) => item.status !== "EXISTING" && relationJoins.value[relationKey(item)],
  ),
);

async function submit() {
  if (!preview.value) return;
  importing.value = true;
  try {
    result.value = await importOntologyTemplate(props.subjectId, preview.value.key, {
      concepts: (preview.value.concepts ?? []).map((item) => ({
        code: item.code,
        table_id: conceptTables.value[item.code] || null,
      })),
      relations: (preview.value.relations ?? []).map((item) => ({
        from_code: item.from_code,
        to_code: item.to_code,
        name: item.name,
        table_relation_id: relationJoins.value[relationKey(item)] || null,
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
  <DialogRoot :open="open" @update:open="(value) => !value && close()">
    <DialogPortal>
      <DialogOverlay class="ontology-overlay" />
      <DialogContent class="ontology-drawer">
        <header class="border-b border-[var(--stroke-default)] px-4 py-4 sm:px-6 sm:py-5">
          <div class="flex items-center justify-between gap-3">
            <DialogTitle class="text-lg font-semibold">{{
              t("ontology.template.title")
            }}</DialogTitle>
            <el-button text :icon="X" :aria-label="t('common.cancel')" @click="close" />
          </div>
          <DialogDescription class="mt-1 text-sm text-[var(--ink-secondary)]">
            {{ t("ontology.template.hint") }}
          </DialogDescription>
        </header>

        <div class="min-h-0 min-w-0 flex-1 overflow-y-auto px-4 py-4 sm:px-6 sm:py-5">
          <template v-if="step === 'pick'">
            <div v-loading="loadingTemplates" class="grid gap-3">
              <button
                v-for="item in templates"
                :key="item.key"
                type="button"
                class="cursor-pointer rounded-md border border-[var(--stroke-default)] bg-[var(--surface-default)] p-4 text-left transition-colors hover:border-[var(--ep-color-primary)]"
                @click="selectedKey = item.key"
              >
                <div class="flex items-center justify-between gap-3">
                  <span class="font-medium">{{ item.name }}</span>
                  <el-tag size="small" :type="selectedKey === item.key ? 'primary' : 'info'">
                    {{ item.key }}
                  </el-tag>
                </div>
                <p class="mt-2 text-sm text-[var(--ink-secondary)]">{{ item.description }}</p>
                <p class="mt-2 text-xs text-[var(--ink-tertiary)]">
                  {{
                    t("ontology.template.counts", {
                      concepts: item.concept_count,
                      relations: item.relation_count,
                    })
                  }}
                </p>
              </button>
              <el-empty
                v-if="!loadingTemplates && !templates.length"
                :description="t('ontology.template.empty')"
                :image-size="60"
              />
            </div>
          </template>

          <template v-else-if="step === 'preview' && preview">
            <p class="mb-3 text-sm text-[var(--ink-secondary)]">{{ preview.description }}</p>
            <h3 class="mb-2 text-sm font-semibold">{{ t("ontology.template.concepts") }}</h3>
            <div class="mb-5 grid gap-3">
              <div
                v-for="item in preview.concepts"
                :key="item.code"
                class="rounded-md border border-[var(--stroke-default)] p-3"
              >
                <div class="flex flex-wrap items-center justify-between gap-2">
                  <div class="min-w-0">
                    <span class="font-medium">{{ item.name }}</span>
                    <span class="ml-2 text-xs text-[var(--ink-tertiary)]">{{ item.code }}</span>
                  </div>
                  <el-tag size="small" :type="statusTag(item.status)">
                    {{ t(`ontology.template.status.${item.status}`) }}
                  </el-tag>
                </div>
                <p class="mt-1 text-xs text-[var(--ink-secondary)]">
                  {{ item.table_name }} · {{ item.primary_key_column
                  }}<template v-if="item.display_column"> · {{ item.display_column }}</template>
                </p>
                <el-select
                  v-model="conceptTables[item.code]"
                  class="mt-2 w-full"
                  size="small"
                  clearable
                  :placeholder="t('ontology.template.selectTable')"
                  :disabled="item.status === 'EXISTING'"
                >
                  <el-option
                    v-for="candidate in item.candidates"
                    :key="candidate.table_id"
                    :value="candidate.table_id"
                    :label="
                      candidate.schema ? `${candidate.schema}.${candidate.name}` : candidate.name
                    "
                  />
                </el-select>
              </div>
            </div>

            <h3 class="mb-2 text-sm font-semibold">{{ t("ontology.template.relations") }}</h3>
            <div class="grid gap-3">
              <div
                v-for="item in preview.relations"
                :key="relationKey(item)"
                class="rounded-md border border-[var(--stroke-default)] p-3"
              >
                <div class="flex flex-wrap items-center justify-between gap-2">
                  <div class="min-w-0">
                    <span class="font-medium">{{ item.name }}</span>
                    <span class="ml-2 text-xs text-[var(--ink-tertiary)]">
                      {{ item.from_code }} → {{ item.to_code }} · {{ item.cardinality }}
                    </span>
                  </div>
                  <el-tag size="small" :type="statusTag(item.status)">
                    {{ t(`ontology.template.status.${item.status}`) }}
                  </el-tag>
                </div>
                <el-select
                  v-model="relationJoins[relationKey(item)]"
                  class="mt-2 w-full"
                  size="small"
                  clearable
                  :placeholder="t('ontology.template.selectRelation')"
                  :disabled="item.status === 'EXISTING'"
                >
                  <el-option
                    v-for="candidate in item.candidates"
                    :key="candidate.id"
                    :value="candidate.id"
                    :label="candidate.name"
                  >
                    <span>{{ candidate.name }}</span>
                    <span class="ml-2 text-xs text-[var(--ink-tertiary)]">
                      {{ candidate.fact_table_name }}.{{ candidate.fact_column }} →
                      {{ candidate.dimension_table_name }}.{{ candidate.dimension_column }}
                    </span>
                  </el-option>
                </el-select>
              </div>
            </div>
          </template>

          <template v-else-if="step === 'done' && result">
            <div class="grid gap-2">
              <div
                v-for="item in result.items"
                :key="`${item.kind}-${item.code}`"
                class="flex items-center justify-between gap-2 rounded-md border border-[var(--stroke-default)] px-3 py-2 text-sm"
              >
                <span class="min-w-0 truncate">
                  {{ item.kind === "CONCEPT" ? t("ontology.concept") : t("ontology.relation") }} ·
                  {{ item.name }}
                </span>
                <el-tag
                  size="small"
                  :type="
                    item.status === 'CREATED'
                      ? 'success'
                      : item.status === 'FAILED'
                        ? 'danger'
                        : 'info'
                  "
                >
                  {{ t(`ontology.template.result.${item.status}`) }}
                </el-tag>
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

        <footer class="drawer-footer border-t border-[var(--stroke-default)] px-4 py-3 sm:px-6">
          <template v-if="step === 'pick'">
            <span />
            <el-button @click="close">{{ t("common.cancel") }}</el-button>
            <el-button
              type="primary"
              :disabled="!selectedKey"
              :loading="loadingPreview"
              @click="loadPreview"
            >
              {{ t("ontology.template.preview") }}
            </el-button>
          </template>
          <template v-else-if="step === 'preview'">
            <el-button text @click="preview = undefined">{{
              t("ontology.template.back")
            }}</el-button>
            <span />
            <el-button type="primary" :loading="importing" @click="submit">
              {{
                t("ontology.template.import", {
                  count: importableConcepts.length + importableRelations.length,
                })
              }}
            </el-button>
          </template>
          <template v-else>
            <span />
            <el-button type="primary" @click="close">{{ t("common.close") }}</el-button>
          </template>
        </footer>
      </DialogContent>
    </DialogPortal>
  </DialogRoot>
</template>

<style scoped>
.ontology-overlay {
  position: fixed;
  inset: 0;
  z-index: 2100;
  background: var(--ep-overlay-color-lighter);
}
.ontology-drawer {
  position: fixed;
  inset: 0 0 0 auto;
  z-index: 2101;
  display: flex;
  flex-direction: column;
  width: min(100%, 640px);
  background: var(--surface-default);
  color: var(--ink-primary);
  box-shadow: var(--ep-box-shadow-dark);
}
.drawer-footer {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 8px;
  padding-block-end: max(12px, env(safe-area-inset-bottom));
}
.drawer-footer > :first-child:not(span) {
  margin-inline-end: auto;
}
</style>
