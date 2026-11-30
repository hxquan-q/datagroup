<script setup lang="ts">
import { ref } from "vue";
import { useI18n } from "vue-i18n";
import { useLocalStorage } from "@vueuse/core";
import { listModels, type ModelVO } from "~/api/assistantChat";

const { t } = useI18n();

const models = ref<ModelVO[]>([]);
const defaultModelId = useLocalStorage("xiaoai.playground.defaultModelId", "");
const thinkingStrength = useLocalStorage("xiaoai.playground.thinkingStrength", "medium");
const loading = ref(true);

(async () => {
  try {
    models.value = ((await listModels()) as unknown as ModelVO[]).filter(
      (m) => m.enabled !== false,
    );
  } catch {
    /* non-admin users cannot list models */
  } finally {
    loading.value = false;
  }
})();
</script>

<template>
  <div class="p-5 md:p-6 max-w-3xl">
    <h1 class="text-[20px] font-bold leading-tight">{{ t("playgroundSettings.title") }}</h1>
    <p class="text-[13px] text-[var(--ep-text-color-secondary)] mt-1 mb-5">
      {{ t("playgroundSettings.subtitle") }}
    </p>

    <div
      class="rounded-xl border border-[var(--ep-border-color-lighter)] bg-[var(--ep-bg-color)] p-5 flex flex-col gap-5"
    >
      <div>
        <p class="text-[14px] font-semibold mb-1">{{ t("playgroundSettings.defaultModel") }}</p>
        <p class="text-[12px] text-[var(--ep-text-color-secondary)] mb-2">
          {{ t("playgroundSettings.defaultModelHint") }}
        </p>
        <el-select
          v-model="defaultModelId"
          class="w-[280px]"
          :placeholder="t('playgroundSettings.platformDefault')"
        >
          <el-option value="" :label="t('playgroundSettings.platformDefault')" />
          <el-option v-for="m in models" :key="m.id" :value="m.id" :label="m.model_name" />
        </el-select>
      </div>

      <div>
        <p class="text-[14px] font-semibold mb-1">{{ t("playgroundSettings.thinkingStrength") }}</p>
        <p class="text-[12px] text-[var(--ep-text-color-secondary)] mb-2">
          {{ t("playgroundSettings.thinkingStrengthHint") }}
        </p>
        <el-radio-group v-model="thinkingStrength">
          <el-radio-button value="low">{{ t("playgroundSettings.low") }}</el-radio-button>
          <el-radio-button value="medium">{{ t("playgroundSettings.medium") }}</el-radio-button>
          <el-radio-button value="high">{{ t("playgroundSettings.high") }}</el-radio-button>
        </el-radio-group>
      </div>
    </div>
  </div>
</template>
