<route lang="yaml">
meta:
  admin: true
</route>

<script lang="ts">
import type { QueryClient } from "@tanstack/vue-query";
import {
  datasourceKeys,
  mcpReleaseKeys,
  ontologyKeys,
  relationColumnKeys,
  subjectKeys,
  tableInfoKeys,
  workbenchKeys,
} from "~/api/query-keys";

export type DictionaryTab = "workbook" | "ai-dictionary";

/** Marks cached views that can show workbook-managed semantics as stale after a save. */
export function invalidateWorkbookQueries(
  client: Pick<QueryClient, "invalidateQueries">,
  subjectId: string,
  datasourceId?: string,
) {
  return Promise.all([
    client.invalidateQueries({ queryKey: subjectKeys.subject(subjectId) }),
    client.invalidateQueries({ queryKey: subjectKeys.lists() }),
    client.invalidateQueries({
      queryKey: datasourceId ? tableInfoKeys.list(datasourceId) : datasourceKeys.all,
    }),
    client.invalidateQueries({ queryKey: relationColumnKeys.all }),
    client.invalidateQueries({ queryKey: ontologyKeys.subject(subjectId) }),
    client.invalidateQueries({ queryKey: workbenchKeys.all }),
    client.invalidateQueries({ queryKey: mcpReleaseKeys.all }),
  ]);
}
</script>

<script setup lang="ts">
import { Textarea } from "~/components/ui/textarea";
import { Button } from "~/components/ui/button";
import { Download, LoaderCircle, Upload } from "@lucide/vue";
import { computed, ref, watch } from "vue";
import { useMediaQuery } from "@vueuse/core";
import { useQueryClient } from "@tanstack/vue-query";
import { useI18n } from "vue-i18n";
import type { UploadFile } from "element-plus";
import {
  downloadDictionaryTemplate,
  type AssistantDraftItem,
  type UnmatchedDictionaryRow,
} from "~/api/assistant";
import { notifyError } from "~/api/http";
import DataTableShell from "~/components/common/DataTableShell.vue";
import ListCellText from "~/components/common/ListCellText.vue";
import SegmentedTabs, { type SegmentedTabItem } from "~/components/common/SegmentedTabs.vue";
import StatusBadge from "~/components/common/StatusBadge.vue";
import WorkSurface from "~/components/common/WorkSurface.vue";
import DictionaryUnmatchedRows from "~/components/subject/DictionaryUnmatchedRows.vue";
import SemanticWorkbookPanel from "~/components/subject/SemanticWorkbookPanel.vue";
import { useDictionaryImport } from "~/components/subject/useDictionaryImport";
import Empty from "~/components/ui/empty/Empty.vue";
import EmptyDescription from "~/components/ui/empty/EmptyDescription.vue";
import EmptyHeader from "~/components/ui/empty/EmptyHeader.vue";
import { downloadBlob } from "~/utils/download";

defineOptions({ inheritAttrs: false });
const props = defineProps<{ subjectId: string; datasourceId?: string }>();
const activeTab = defineModel<DictionaryTab>("tab", { default: "workbook" });
const { t } = useI18n();
const queryClient = useQueryClient();
const canFitViewport = useMediaQuery("(min-width: 768px) and (min-height: 30rem)");
const tabs = computed<SegmentedTabItem[]>(() => [
  { key: "workbook", label: t("semanticWorkbook.dictionary.workbook") },
  { key: "ai-dictionary", label: t("semanticWorkbook.dictionary.aiDictionary") },
]);
const dictionary = useDictionaryImport(() => props.subjectId);
const file = ref<File>();
const instructions = ref("");
const items = ref<AssistantDraftItem[]>([]);
const unmatchedRows = ref<UnmatchedDictionaryRow[]>([]);
const previewed = ref(false);
const loading = ref(false);
const applying = ref<AssistantDraftItem>();
const modelMissing = ref(false);
const invalidFile = ref(false);
const downloadingTemplate = ref(false);

function clearFile() {
  file.value = undefined;
  invalidFile.value = false;
}

function selectFile(upload: UploadFile) {
  const selected = upload.raw;
  invalidFile.value = Boolean(selected && !selected.name.toLowerCase().endsWith(".xlsx"));
  file.value = invalidFile.value ? undefined : selected;
}
watch([file, instructions, invalidFile], () => {
  items.value = [];
  unmatchedRows.value = [];
  previewed.value = false;
  modelMissing.value = false;
});
watch(
  () => props.subjectId,
  () => {
    file.value = undefined;
    instructions.value = "";
    items.value = [];
    unmatchedRows.value = [];
    previewed.value = false;
    modelMissing.value = false;
    invalidFile.value = false;
  },
);

async function downloadTemplate() {
  downloadingTemplate.value = true;
  try {
    downloadBlob(
      await downloadDictionaryTemplate(props.subjectId),
      t("assistant.dictionaryTemplateFile"),
    );
  } catch (error) {
    notifyError(error, t("assistant.dictionaryTemplateFailed"));
  } finally {
    downloadingTemplate.value = false;
  }
}

function onWorkbookApplied() {
  void invalidateWorkbookQueries(queryClient, props.subjectId, props.datasourceId);
}

async function preview() {
  if (loading.value || applying.value || invalidFile.value) return;
  const source = file.value;
  const context = instructions.value;
  loading.value = true;
  try {
    const result = await dictionary.preview(source, context);
    if (file.value !== source || instructions.value !== context) return;
    items.value = result.items;
    unmatchedRows.value = result.unmatched_rows;
    modelMissing.value = !result.llm_configured;
    previewed.value = true;
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    loading.value = false;
  }
}

async function apply(item: AssistantDraftItem) {
  applying.value = item;
  try {
    await dictionary.apply([item], items.value);
  } finally {
    applying.value = undefined;
  }
}
</script>

<template>
  <SegmentedTabs
    v-model="activeTab"
    :tabs="tabs"
    class="dictionary-tabs"
    :aria-label="t('semanticWorkbook.dictionary.label')"
  />
  <SemanticWorkbookPanel
    v-if="activeTab === 'workbook'"
    :key="subjectId"
    :subject-id="subjectId"
    @applied="onWorkbookApplied"
  />
  <WorkSurface v-else fill-available :title="t('assistant.dictionary')">
    <div class="flex flex-col gap-4">
      <form class="dictionary-form flex flex-col gap-4" @submit.prevent="preview">
        <div class="flex flex-wrap items-center gap-3">
          <Button
            type="button"
            variant="outline"
            :disabled="downloadingTemplate"
            @click="downloadTemplate"
            ><LoaderCircle
              v-if="downloadingTemplate"
              class="animate-spin motion-reduce:animate-none"
              aria-hidden="true"
            /><Download v-else aria-hidden="true" />
            {{ t("assistant.dictionaryTemplate") }}
          </Button>
          <el-upload
            :auto-upload="false"
            :show-file-list="false"
            accept=".xlsx"
            :disabled="loading || !!applying"
            :on-change="selectFile"
          >
            <Button type="button" variant="outline" :disabled="loading || !!applying"
              ><Upload aria-hidden="true" />
              {{ t("assistant.uploadDict") }}
            </Button>
          </el-upload>
          <span v-if="file" class="dictionary-file" :title="file.name">{{ file.name }}</span>
          <Button
            v-if="file || invalidFile"
            type="button"
            variant="link"
            :disabled="loading || !!applying"
            @click="clearFile"
          >
            {{ t("common.remove") }}
          </Button>
        </div>
        <p v-if="invalidFile" role="alert" class="text-[var(--ep-color-danger)]">
          {{ t("assistant.invalidDictionary") }}
        </p>
        <p v-else-if="!file" class="dictionary-hint">
          {{ t("assistant.dictionaryHint") }}
        </p>
        <label class="flex flex-col gap-2">
          {{ t("assistant.instructions") }}
          <Textarea v-model="instructions" :disabled="!!applying" :rows="3" />
        </label>
        <Button
          type="submit"
          variant="outline"
          class="self-start"
          :disabled="loading || invalidFile || !!applying || (!file && !instructions.trim())"
          ><LoaderCircle
            v-if="loading"
            class="animate-spin motion-reduce:animate-none"
            aria-hidden="true"
          />{{ t("assistant.generate") }}</Button
        >
      </form>
      <p v-if="modelMissing" class="text-[var(--ep-text-color-secondary)]">
        {{ t("assistant.llmMissing") }}
      </p>
      <DictionaryUnmatchedRows :rows="unmatchedRows" />
      <Empty v-if="previewed && !items.length" class="p-6">
        <EmptyHeader>
          <EmptyDescription>{{ t("assistant.empty") }}</EmptyDescription>
        </EmptyHeader>
      </Empty>
      <DataTableShell v-if="items.length" compact>
        <el-table
          :data="items"
          :max-height="canFitViewport ? 480 : undefined"
          class="console-responsive-table console-list-table"
        >
          <el-table-column prop="target_key" :label="t('common.name')" min-width="160">
            <template #default="{ row }"><ListCellText :value="row.target_key" /></template>
          </el-table-column>
          <el-table-column :label="t('assistant.field')" width="120">
            <template #default="{ row }">
              {{ row.field === "aliases" ? t("common.aliases") : t("common.description") }}
            </template>
          </el-table-column>
          <el-table-column prop="current_value" :label="t('assistant.current')" min-width="140">
            <template #default="{ row }"><ListCellText :value="row.current_value" /></template>
          </el-table-column>
          <el-table-column prop="suggested_value" :label="t('assistant.suggested')" min-width="160">
            <template #default="{ row }"><ListCellText :value="row.suggested_value" /></template>
          </el-table-column>
          <el-table-column prop="evidence" :label="t('assistant.evidence')" min-width="140">
            <template #default="{ row }"><ListCellText :value="row.evidence" /></template>
          </el-table-column>
          <el-table-column :label="t('assistant.reviewStatus')" min-width="145" align="right">
            <template #default="{ row }">
              <StatusBadge v-if="row.status === 'already_applied'" tone="success">{{
                t("assistant.applied")
              }}</StatusBadge>
              <Button
                v-else-if="row.status === 'ready' || row.status === 'needs_confirmation'"
                type="button"
                variant="link"
                :disabled="applying === row || !!applying || loading"
                @click="apply(row as AssistantDraftItem)"
                ><LoaderCircle
                  v-if="applying === row"
                  class="animate-spin motion-reduce:animate-none"
                  aria-hidden="true"
                />
                {{ t("assistant.apply") }}
              </Button>
              <span v-else :title="row.issues?.join('; ')">{{ row.question || "—" }}</span>
            </template>
          </el-table-column>
        </el-table>
      </DataTableShell>
    </div>
  </WorkSurface>
</template>

<style scoped>
.dictionary-tabs {
  margin-bottom: 12px;
}

.dictionary-hint {
  margin: 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.5;
}

.dictionary-file {
  min-width: 0;
  overflow: hidden;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  text-overflow: ellipsis;
  white-space: nowrap;
}
</style>
