<script setup lang="ts">
import { ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import type { UploadFile } from "element-plus";
import { Upload } from "@lucide/vue";
import type { AssistantDraftItem } from "~/api/assistant";
import { notifyError } from "~/api/http";
import { useDictionaryImport } from "~/components/subject/useDictionaryImport";
import Empty from "~/components/ui/empty/Empty.vue";
import EmptyDescription from "~/components/ui/empty/EmptyDescription.vue";
import EmptyHeader from "~/components/ui/empty/EmptyHeader.vue";

defineOptions({ inheritAttrs: false });
const props = defineProps<{ subjectId: string }>();
const { t } = useI18n();
const dictionary = useDictionaryImport(() => props.subjectId);
const file = ref<File>();
const instructions = ref("");
const items = ref<AssistantDraftItem[]>([]);
const previewed = ref(false);
const loading = ref(false);
const applying = ref<AssistantDraftItem>();
const modelMissing = ref(false);
const invalidFile = ref(false);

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
  previewed.value = false;
  modelMissing.value = false;
});

async function preview() {
  if (loading.value || applying.value || invalidFile.value) return;
  const source = file.value;
  const context = instructions.value;
  loading.value = true;
  try {
    const result = await dictionary.preview(source, context);
    if (file.value !== source || instructions.value !== context) return;
    items.value = result.items;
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
  <WorkSurface :title="t('assistant.dictionary')">
    <div class="flex flex-col gap-4">
      <form class="dictionary-form flex flex-col gap-4" @submit.prevent="preview">
        <div class="flex flex-wrap items-center gap-3">
          <el-upload
            :auto-upload="false"
            :show-file-list="false"
            accept=".xlsx"
            :disabled="loading || !!applying"
            :on-change="selectFile"
          >
            <el-button :icon="Upload" :disabled="loading || !!applying">
              {{ t("assistant.uploadDict") }}
            </el-button>
          </el-upload>
          <span v-if="file" class="dictionary-file" :title="file.name">{{ file.name }}</span>
          <el-button
            v-if="file || invalidFile"
            link
            :disabled="loading || !!applying"
            @click="clearFile"
          >
            {{ t("common.remove") }}
          </el-button>
        </div>
        <p v-if="invalidFile" role="alert" class="text-[var(--ep-color-danger)]">
          {{ t("assistant.invalidDictionary") }}
        </p>
        <label class="flex flex-col gap-2">
          {{ t("assistant.instructions") }}
          <el-input v-model="instructions" :disabled="!!applying" type="textarea" :rows="3" />
        </label>
        <el-button
          class="self-start"
          native-type="submit"
          :loading="loading"
          :disabled="invalidFile || !!applying || (!file && !instructions.trim())"
          >{{ t("assistant.generate") }}</el-button
        >
      </form>
      <p v-if="modelMissing" class="text-[var(--ep-text-color-secondary)]">
        {{ t("assistant.llmMissing") }}
      </p>
      <Empty v-if="previewed && !items.length" class="p-6">
        <EmptyHeader>
          <EmptyDescription>{{ t("assistant.empty") }}</EmptyDescription>
        </EmptyHeader>
      </Empty>
      <DataTableShell v-if="items.length" compact>
        <el-table :data="items" class="console-responsive-table console-list-table">
          <el-table-column prop="target_key" :label="t('common.name')" min-width="160">
            <template #default="{ row }"><ListCellText :value="row.target_key" /></template>
          </el-table-column>
          <el-table-column prop="field" :label="t('assistant.field')" width="120" />
          <el-table-column prop="current_value" :label="t('assistant.current')" min-width="140">
            <template #default="{ row }"><ListCellText :value="row.current_value" /></template>
          </el-table-column>
          <el-table-column prop="suggested_value" :label="t('assistant.suggested')" min-width="160">
            <template #default="{ row }"><ListCellText :value="row.suggested_value" /></template>
          </el-table-column>
          <el-table-column prop="evidence" :label="t('assistant.evidence')" min-width="140">
            <template #default="{ row }"><ListCellText :value="row.evidence" /></template>
          </el-table-column>
          <!-- @vue-generic {AssistantDraftItem} -->
          <el-table-column :label="t('assistant.reviewStatus')" min-width="145" align="right">
            <template #default="{ row }">
              <StatusBadge v-if="row.status === 'already_applied'" tone="success">{{
                t("assistant.applied")
              }}</StatusBadge>
              <el-button
                v-else-if="row.status === 'ready' || row.status === 'needs_confirmation'"
                plain
                link
                :disabled="!!applying || loading"
                :loading="applying === row"
                @click="apply(row)"
              >
                {{ t("assistant.apply") }}
              </el-button>
              <span v-else :title="row.issues?.join('; ')">{{ row.question || "—" }}</span>
            </template>
          </el-table-column>
        </el-table>
      </DataTableShell>
    </div>
  </WorkSurface>
</template>

<style scoped>
/* The upload form keeps the reading width of the other settings forms; the preview table
   below it still gets the full panel. */
.dictionary-form {
  max-width: 760px;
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
