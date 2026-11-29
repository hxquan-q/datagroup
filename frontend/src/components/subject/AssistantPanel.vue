<script setup lang="ts">
import { ref } from "vue";
import { ElMessage } from "element-plus";
import { useI18n } from "vue-i18n";
import { Sparkles, Upload, CircleCheck, CircleAlert } from "@lucide/vue";
import { previewAssistant, applyAssistantItem, type AssistantDraftItem } from "~/api/assistant";
import { notifyError } from "~/api/http";

const props = defineProps<{ subjectId: string }>();
const { t } = useI18n();

const instructions = ref("");
const fileName = ref("");
const fileInput = ref<HTMLInputElement | null>(null);
const fileBase64 = ref<string | null>(null);
const loading = ref(false);
const items = ref<AssistantDraftItem[]>([]);
const applyStates = ref<Record<number, string>>({});
const llmMissing = ref(false);

function onFileChange(event: Event) {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0];
  if (!file) return;
  fileName.value = file.name;
  const reader = new FileReader();
  reader.onload = () => {
    const result = reader.result as string;
    fileBase64.value = result.slice(result.indexOf(",") + 1);
  };
  reader.readAsDataURL(file);
}

async function runPreview() {
  loading.value = true;
  applyStates.value = {};
  try {
    const resp = await previewAssistant(props.subjectId, fileBase64.value, instructions.value);
    items.value = resp.items;
    llmMissing.value = !resp.llm_configured;
    if (resp.items.length === 0) {
      ElMessage.info(t("assistant.empty"));
    }
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    loading.value = false;
  }
}

async function apply(item: AssistantDraftItem, index: number) {
  applyStates.value[index] = "applying";
  try {
    const resp = await applyAssistantItem(props.subjectId, item);
    applyStates.value[index] = resp.result;
    ElMessage.success(t("assistant.applied"));
  } catch (error) {
    applyStates.value[index] = "error";
    notifyError(error, t("common.operationFailed"));
  }
}

function statusType(status: string): "success" | "warning" | "info" {
  if (status === "ready") return "success";
  if (status === "already_applied") return "info";
  return "warning";
}
</script>

<template>
  <div class="flex flex-col gap-4">
    <div class="panel p-5 flex flex-col gap-3">
      <div class="flex items-center gap-2 text-[15px] font-semibold text-[var(--ep-text-color-primary)]">
        <Sparkles :size="16" class="text-[var(--xiaoai-color-primary,#409eff)]" />
        {{ t("assistant.title") }}
      </div>
      <el-input
        v-model="instructions"
        type="textarea"
        :rows="2"
        :placeholder="t('assistant.instructionsPlaceholder')"
      />
      <div class="flex flex-wrap items-center gap-3">
        <label
          class="el-button el-button--default el-button--small cursor-pointer inline-flex items-center gap-1"
          tabindex="0"
          role="button"
          @keydown.enter.prevent="fileInput?.click()"
          @keydown.space.prevent="fileInput?.click()"
        >
          <Upload :size="14" />
          {{ fileName || t("assistant.uploadDict") }}
          <input ref="fileInput" type="file" accept=".xlsx" class="hidden" @change="onFileChange" />
        </label>
        <el-button type="primary" :loading="loading" @click="runPreview">{{ t("assistant.generate") }}</el-button>
        <span v-if="llmMissing" class="text-xs text-[var(--ep-color-warning)]">{{ t("assistant.llmMissing") }}</span>
      </div>
    </div>

    <div v-if="items.length" class="flex flex-col gap-3">
      <div
        v-for="(item, index) in items"
        :key="index"
        class="panel p-4 flex flex-col gap-2"
      >
        <div class="flex flex-wrap items-center gap-2">
          <el-tag size="small" :type="statusType(item.status)" effect="light">{{ item.type }}</el-tag>
          <span class="font-mono text-[13px] font-semibold text-[var(--ep-text-color-primary)]">{{ item.target_key }}</span>
          <span class="text-xs text-[var(--ep-text-color-secondary)]">{{ item.field }}</span>
          <span class="flex-1" />
          <el-button
            v-if="item.status !== 'already_applied' && applyStates[index] !== 'applied' && applyStates[index] !== 'already_applied'"
            type="primary"
            size="small"
            :loading="applyStates[index] === 'applying'"
            @click="apply(item, index)"
          >
            {{ t("assistant.apply") }}
          </el-button>
          <span v-if="applyStates[index] === 'applied' || applyStates[index] === 'already_applied' || item.status === 'already_applied'"
            class="inline-flex items-center gap-1 text-xs text-[var(--ep-color-success)]">
            <CircleCheck :size="14" />{{ t("assistant.done") }}
          </span>
        </div>
        <div class="grid grid-cols-1 md:grid-cols-2 gap-2 text-[13px]">
          <div class="rounded bg-[var(--ep-fill-color-light)] p-2">
            <div class="text-xs text-[var(--ep-text-color-secondary)]">{{ t("assistant.current") }}</div>
            <div class="break-all">{{ item.current_value || "—" }}</div>
          </div>
          <div class="rounded bg-[var(--ep-fill-color-light)] p-2">
            <div class="text-xs text-[var(--ep-text-color-secondary)]">{{ t("assistant.suggested") }}</div>
            <div class="break-all">{{ item.suggested_value }}</div>
          </div>
        </div>
        <div v-if="item.evidence" class="text-xs text-[var(--ep-text-color-secondary)]">{{ t("assistant.evidence") }}: {{ item.evidence }}</div>
        <div v-if="item.question" class="flex items-start gap-1 text-xs text-[var(--ep-color-warning)]">
          <CircleAlert :size="14" class="mt-px shrink-0" />{{ item.question }}
        </div>
        <div v-if="item.issues?.length" class="text-xs text-[var(--ep-color-warning)]">{{ item.issues.join("; ") }}</div>
      </div>
    </div>
  </div>
</template>
