<script setup lang="ts">
import { ref } from "vue";
import { ElMessageBox } from "element-plus";
import { useI18n } from "vue-i18n";
import { applyAssistantItem, previewAssistant, type AssistantDraftItem } from "~/api/assistant";
import { notifyError } from "~/api/http";

defineOptions({ inheritAttrs: false });
const props = defineProps<{ subjectId: string }>();
const emit = defineEmits<{ refresh: [] }>();
const { t } = useI18n();
const file = ref<File>();
const instructions = ref("");
const items = ref<AssistantDraftItem[]>([]);
const previewed = ref(false);
const loading = ref(false);
const applying = ref<AssistantDraftItem>();
const modelMissing = ref(false);
const invalidFile = ref(false);

function selectFile(event: Event) {
  const input = event.target as HTMLInputElement;
  const selected = input.files?.[0];
  invalidFile.value = Boolean(selected && !selected.name.toLowerCase().endsWith(".xlsx"));
  file.value = invalidFile.value ? undefined : selected;
  if (invalidFile.value) input.value = "";
  items.value = [];
  previewed.value = false;
}

function encodeDictionary(source: File): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result).split(",", 2)[1] ?? "");
    reader.onerror = () => reject(reader.error);
    reader.readAsDataURL(source);
  });
}

async function preview() {
  loading.value = true;
  try {
    const result = await previewAssistant(
      props.subjectId,
      file.value ? await encodeDictionary(file.value) : null,
      instructions.value.trim(),
    );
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
  if (item.status === "needs_confirmation") {
    const confirmed = await ElMessageBox.confirm(
      t("assistant.confirmChange"),
      t("common.warning"),
      { type: "warning" },
    ).then(
      () => true,
      () => false,
    );
    if (!confirmed) return;
  }
  applying.value = item;
  try {
    await applyAssistantItem(props.subjectId, item);
    emit("refresh");
    item.status = "already_applied";
    if (item.type === "column_description") {
      for (const other of items.value) {
        if (
          other !== item &&
          other.type === item.type &&
          other.target_key === item.target_key &&
          other.status !== "already_applied"
        ) {
          other.current_value = item.suggested_value;
          other.status = "needs_confirmation";
        }
      }
    }
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    applying.value = undefined;
  }
}
</script>

<template>
  <PageSection :title="t('assistant.dictionary')">
    <div class="flex flex-col gap-4">
      <form class="flex flex-col gap-4" @submit.prevent="preview">
        <label class="flex flex-col gap-2">
          {{ t("assistant.uploadDict") }}
          <input
            class="max-w-full"
            type="file"
            accept=".xlsx"
            :disabled="loading || !!applying"
            @change="selectFile"
          />
        </label>
        <p v-if="invalidFile" role="alert" class="text-[var(--ep-color-danger)]">
          {{ t("assistant.invalidDictionary") }}
        </p>
        <el-input
          v-model="instructions"
          type="textarea"
          :rows="3"
          :aria-label="t('assistant.instructions')"
        />
        <el-button
          class="self-start"
          native-type="submit"
          :loading="loading"
          :disabled="!!applying || (!file && !instructions.trim())"
          >{{ t("assistant.generate") }}</el-button
        >
      </form>
      <p v-if="modelMissing" class="text-[var(--ep-text-color-secondary)]">
        {{ t("assistant.llmMissing") }}
      </p>
      <el-empty v-if="previewed && !items.length" :description="t('assistant.empty')" />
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
  </PageSection>
</template>
