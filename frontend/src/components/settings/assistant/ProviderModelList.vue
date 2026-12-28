<script setup lang="ts">
import { Button } from "~/components/ui/button";
import { LoaderCircle } from "@lucide/vue";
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
  <div class="border-t border-[var(--stroke-default)] pt-3">
    <p v-if="!models.length" class="m-0 py-1 text-body text-[var(--ink-secondary)]">
      {{ t("assistantSettings.noModels") }}
    </p>

    <ul v-else class="m-0 flex list-none flex-col divide-y divide-[var(--stroke-default)] p-0">
      <li
        v-for="model in models"
        :key="model.id"
        class="flex flex-wrap items-center justify-between gap-x-4 gap-y-2 rounded-lg px-2 py-2.5 transition-colors hover:bg-[var(--surface-subtle)]"
      >
        <div class="flex min-w-0 flex-1 flex-wrap items-center gap-2">
          <span class="break-all font-mono text-body font-semibold text-[var(--ink-heading)]">
            {{ model.model_name }}
          </span>
          <StatusBadge v-if="model.is_default" variant="tag">
            {{ t("assistantSettings.defaultModel") }}
          </StatusBadge>
          <StatusBadge
            :tone="model.enabled ? (model.chat_capable ? 'success' : 'warning') : 'neutral'"
          >
            {{
              !model.enabled
                ? t("assistantSettings.disabled")
                : model.chat_capable
                  ? t("assistantSettings.enabled")
                  : settingsT("notAvailableInChat")
            }}
          </StatusBadge>
          <StatusBadge v-for="effort in model.reasoning_efforts" :key="effort" variant="tag">
            {{ settingsT(effort) }}
          </StatusBadge>
        </div>

        <div class="flex flex-wrap items-center gap-x-3 gap-y-1">
          <Button
            v-if="model.enabled && !model.chat_capable"
            type="button"
            variant="link"
            :disabled="disabled || Boolean(busyModel)"
            @click="emit('allowChat', model)"
            ><LoaderCircle v-if="busyModel === model.id" class="animate-spin" aria-hidden="true" />
            {{ settingsT("allowChat") }}
          </Button>
          <Button
            v-if="model.enabled && !model.is_default && providerEnabled !== false"
            type="button"
            variant="link"
            :disabled="disabled || Boolean(busyModel)"
            @click="emit('setDefault', model)"
            ><LoaderCircle v-if="busyModel === model.id" class="animate-spin" aria-hidden="true" />
            {{ t("assistantSettings.makeDefault") }}
          </Button>
          <Button
            type="button"
            variant="link"
            :disabled="disabled || Boolean(busyModel)"
            @click="emit('edit', model)"
          >
            {{ settingsT("configureReasoning") }}
          </Button>
          <Button
            type="button"
            variant="link"
            :disabled="disabled || Boolean(busyModel)"
            @click="emit('toggle', model)"
            ><LoaderCircle v-if="busyModel === model.id" class="animate-spin" aria-hidden="true" />
            {{ model.enabled ? t("assistantSettings.disable") : t("assistantSettings.enable") }}
          </Button>
          <Button
            type="button"
            variant="link-destructive"
            :disabled="disabled || Boolean(busyModel)"
            @click="emit('delete', model)"
            ><LoaderCircle v-if="busyModel === model.id" class="animate-spin" aria-hidden="true" />
            {{ t("common.delete") }}
          </Button>
        </div>
      </li>
    </ul>
  </div>
</template>
