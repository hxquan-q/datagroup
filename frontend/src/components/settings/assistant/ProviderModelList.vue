<script setup lang="ts">
import { useI18n } from "vue-i18n";
import type { ModelVO } from "~/api/assistantChat";
import { useAssistantSettingsMessages } from "./assistantSettingsMessages";

defineProps<{
  models: ModelVO[];
  busyModel?: string;
  disabled?: boolean;
  providerEnabled?: boolean;
}>();

const emit = defineEmits<{
  edit: [model: ModelVO];
  toggle: [model: ModelVO];
  allowChat: [model: ModelVO];
  setDefault: [model: ModelVO];
  delete: [model: ModelVO];
}>();

const { t } = useI18n({ useScope: "global" });
const settingsT = useAssistantSettingsMessages();
</script>

<template>
  <div class="border-t border-[var(--ep-border-color-lighter)] pt-3">
    <p v-if="!models.length" class="m-0 py-1 text-[13px] text-[var(--ep-text-color-secondary)]">
      {{ t("assistantSettings.noModels") }}
    </p>

    <ul
      v-else
      class="m-0 flex list-none flex-col divide-y divide-[var(--ep-border-color-lighter)] p-0"
    >
      <li
        v-for="model in models"
        :key="model.id"
        class="flex flex-wrap items-center justify-between gap-x-4 gap-y-2 py-2.5 first:pt-0 last:pb-0"
      >
        <div class="flex min-w-0 flex-1 flex-wrap items-center gap-2">
          <span
            class="break-all font-mono text-[13px] font-medium text-[var(--ep-text-color-primary)]"
          >
            {{ model.model_name }}
          </span>
          <el-tag v-if="model.is_default" type="primary" size="small" effect="plain">
            {{ t("assistantSettings.defaultModel") }}
          </el-tag>
          <el-tag
            :type="model.enabled ? (model.chat_capable ? 'success' : 'warning') : 'info'"
            size="small"
            effect="plain"
          >
            {{
              !model.enabled
                ? t("assistantSettings.disabled")
                : model.chat_capable
                  ? t("assistantSettings.enabled")
                  : settingsT("notAvailableInChat")
            }}
          </el-tag>
          <template v-if="model.reasoning_efforts.length">
            <el-tag
              v-for="effort in model.reasoning_efforts"
              :key="effort"
              size="small"
              :type="model.default_reasoning_effort === effort ? 'primary' : 'info'"
              effect="plain"
            >
              {{ settingsT(effort) }}
            </el-tag>
          </template>
        </div>

        <div class="flex flex-wrap items-center gap-x-3 gap-y-1">
          <el-button
            v-if="model.enabled && !model.chat_capable"
            link
            type="primary"
            class="!ml-0"
            :loading="busyModel === model.id"
            :disabled="disabled || Boolean(busyModel)"
            @click="emit('allowChat', model)"
          >
            {{ settingsT("allowChat") }}
          </el-button>
          <el-button
            v-if="model.enabled && !model.is_default && providerEnabled !== false"
            link
            type="primary"
            class="!ml-0"
            :loading="busyModel === model.id"
            :disabled="disabled || Boolean(busyModel)"
            @click="emit('setDefault', model)"
          >
            {{ t("assistantSettings.makeDefault") }}
          </el-button>
          <el-button
            link
            type="primary"
            class="!ml-0"
            :disabled="disabled || Boolean(busyModel)"
            @click="emit('edit', model)"
          >
            {{ settingsT("configureReasoning") }}
          </el-button>
          <el-button
            link
            type="primary"
            class="!ml-0"
            :loading="busyModel === model.id"
            :disabled="disabled || Boolean(busyModel)"
            @click="emit('toggle', model)"
          >
            {{ model.enabled ? t("assistantSettings.disable") : t("assistantSettings.enable") }}
          </el-button>
          <el-button
            link
            type="danger"
            class="!ml-0"
            :loading="busyModel === model.id"
            :disabled="disabled || Boolean(busyModel)"
            @click="emit('delete', model)"
          >
            {{ t("common.delete") }}
          </el-button>
        </div>
      </li>
    </ul>
  </div>
</template>
