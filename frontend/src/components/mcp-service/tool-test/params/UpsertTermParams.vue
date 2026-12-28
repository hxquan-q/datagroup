<script setup lang="ts">
import { TagsInput } from "~/components/ui/tags-input";
import { Textarea } from "~/components/ui/textarea";
import { Button } from "~/components/ui/button";
import { Empty, EmptyHeader, EmptyDescription } from "~/components/ui/empty";
import { computed, reactive, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import { Plus, Trash2 } from "@lucide/vue";
import { stripEmpty } from "~/utils/stripEmpty";
import { allPages } from "~/api/http";
import { getTermsBySubject } from "~/api/subject";
import type { TermVO } from "~/api/subject";

const props = defineProps<{ subjects: { id: string; name: string }[] }>();

const { t } = useI18n();

interface TermRow {
  subject_name: string;
  name: string;
  description: string;
  aliases: string[];
  subject_id?: string; // internal: platform subject id for term lookup (not sent)
}

const form = reactive<{ terms: TermRow[] }>({
  terms: [{ subject_name: "", name: "", description: "", aliases: [] }],
});

const canAddRow = computed(() => {
  const last = form.terms[form.terms.length - 1];
  return !!last && !!last.subject_name && !!last.name;
});

const addRow = () => {
  if (!canAddRow.value) return;
  form.terms.push({ subject_name: "", name: "", description: "", aliases: [] });
};

/** Remove a row; the last one stays disabled so at least one row remains. */
const removeRow = (i: number) => {
  if (form.terms.length > 1) {
    form.terms.splice(i, 1);
  }
};

const subjectIdByName = (name: string) => props.subjects.find((s) => s.name === name)?.id ?? "";

// Term options per subject (platform API list carries current description/aliases)
const termsBySubject = ref<Record<string, TermVO[]>>({});
const termLoading = ref(false);

const ensureTermsLoaded = async (subjectId: string) => {
  if (!subjectId || termsBySubject.value[subjectId]) return;
  termLoading.value = true;
  try {
    termsBySubject.value[subjectId] = await allPages((page) =>
      getTermsBySubject(subjectId, page, 100),
    );
  } catch {
    termsBySubject.value[subjectId] = [];
  } finally {
    termLoading.value = false;
  }
};

const termNamesFor = (entry: TermRow) =>
  (termsBySubject.value[entry.subject_id || ""] || []).map((tm) => tm.name);

/** Subject picked: load its terms, clear dependent fields. */
const onSubjectPicked = async (entry: TermRow) => {
  entry.name = "";
  entry.description = "";
  entry.aliases = [];
  entry.subject_id = subjectIdByName(entry.subject_name);
  await ensureTermsLoaded(entry.subject_id);
};

/**
 * Row mode: "update" = picked an existing term, "create" = typed a new name,
 * null = name not chosen yet.
 */
const modeOf = (entry: TermRow): "update" | "create" | null => {
  if (!entry.subject_id || !entry.name) return null;
  const exists = (termsBySubject.value[entry.subject_id] || []).some(
    (tm) => tm.name === entry.name,
  );
  return exists ? "update" : "create";
};

/**
 * Term picked. Two cases:
 * - selected an existing term → echo its current description/aliases (update flow)
 * - typed a brand-new name (allow-create) → fresh fields (create flow)
 */
const onTermPicked = (entry: TermRow) => {
  const term = (termsBySubject.value[entry.subject_id || ""] || []).find(
    (tm) => tm.name === entry.name,
  );
  entry.description = term?.description ?? "";
  entry.aliases = term?.aliases ? [...term.aliases] : [];
};

const descriptionPlaceholder = (entry: TermRow) =>
  modeOf(entry) === "update"
    ? t("mcpService.toolTest.descriptionPlaceholder")
    : t("common.placeholder.description");

const rowErrors = reactive<Record<number, string>>({});

watch(
  () => form.terms,
  () => Object.keys(rowErrors).forEach((key) => delete rowErrors[Number(key)]),
  { deep: true },
);

function validateRows() {
  Object.keys(rowErrors).forEach((key) => delete rowErrors[Number(key)]);
  let valid = true;
  form.terms.forEach((entry, index) => {
    const missing: string[] = [];
    if (!entry.subject_name) missing.push(t("mcpService.toolTest.fieldSubject"));
    if (!entry.name) missing.push(t("mcpService.toolTest.fieldTerm"));
    if (missing.length > 0) {
      rowErrors[index] = t("mcpService.toolTest.requiredHint", { name: missing.join(" / ") });
      valid = false;
    }
  });
  return valid;
}

defineExpose({
  validate: () => Promise.resolve(validateRows()),
  getArgs: () => ({
    terms: form.terms.map((r) =>
      stripEmpty({
        subject_name: r.subject_name,
        name: r.name,
        description: r.description,
        aliases: r.aliases,
      }),
    ),
  }),
});
</script>

<template>
  <Empty v-if="subjects.length === 0"
    ><EmptyHeader
      ><EmptyDescription>{{
        t("mcpService.toolTest.noSubjectInScope")
      }}</EmptyDescription></EmptyHeader
    ></Empty
  >
  <div v-else class="flex flex-col gap-2.5">
    <div
      v-for="(entry, i) in form.terms"
      :key="i"
      class="flex flex-col gap-2 border border-[var(--ep-border-color-lighter)] rounded-lg p-2.5 bg-[var(--ep-fill-color-blank)] transition-colors hover:border-[var(--ep-border-color)]"
    >
      <!-- Row header: title + delete button -->
      <div class="flex items-center justify-between">
        <span class="text-xs font-semibold text-[var(--ep-text-color-secondary)]">
          {{ t("mcpService.toolTest.termRow", { n: i + 1 }) }}
        </span>
        <Button
          type="button"
          variant="ghost"
          size="icon-sm"
          :aria-label="t('common.delete')"
          :disabled="form.terms.length <= 1"
          class="text-destructive hover:text-destructive"
          @click="removeRow(i)"
          ><Trash2 aria-hidden="true"
        /></Button>
      </div>

      <!-- Subject select -->
      <el-select
        v-model="entry.subject_name"
        :teleported="false"
        size="small"
        class="w-full"
        :placeholder="t('mcpService.toolTest.subjectPlaceholder')"
        filterable
        @change="onSubjectPicked(entry)"
      >
        <el-option v-for="s in subjects" :key="s.id" :label="s.name" :value="s.name" />
      </el-select>

      <!-- Term name select / input -->
      <el-select
        v-model="entry.name"
        :teleported="false"
        size="small"
        class="w-full"
        :placeholder="t('mcpService.toolTest.termNamePlaceholder')"
        filterable
        allow-create
        default-first-option
        :disabled="!entry.subject_name"
        :loading="termLoading"
        @change="onTermPicked(entry)"
      >
        <el-option v-for="n in termNamesFor(entry)" :key="n" :label="n" :value="n" />
      </el-select>

      <!-- Description textarea -->
      <Textarea
        v-model="entry.description"
        :rows="2"
        maxlength="500"
        :placeholder="descriptionPlaceholder(entry)"
      /><span class="ml-auto text-xs tabular-nums text-text-muted"
        >{{ entry.description?.length ?? 0 }} / 500</span
      >

      <TagsInput
        v-model="entry.aliases"
        class="w-full"
        :placeholder="t('mcpService.toolTest.aliasesPlaceholder')"
      />
      <p v-if="rowErrors[i]" class="tool-test-field-error">{{ rowErrors[i] }}</p>
    </div>

    <Button
      type="button"
      variant="outline"
      size="sm"
      class="w-full !border-dashed"
      :disabled="!canAddRow"
      @click="addRow"
      ><Plus aria-hidden="true" />
      {{ t("mcpService.toolTest.addTerm") }}
    </Button>
  </div>
</template>
