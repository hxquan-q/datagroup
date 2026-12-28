<script setup lang="ts">
import ListRowActions from "~/components/common/ListRowActions.vue";
import { useI18n } from "vue-i18n";
import type { ModelVO } from "~/api/assistantChat";
import { useAssistantSettingsMessages } from "./assistantSettingsMessages";

export interface ModelOperation {
  model: string;
  action: "toggle" | "allowChat" | "default" | "delete";
}

const props = defineProps<{
  models: ModelVO[];
  busyModel?: ModelOperation;
  disabled?: boolean;
  providerEnabled?: boolean;
}>();

const emit = defineEmits<{
  edit: [model: ModelVO];
  change: [model: ModelVO, action: ModelOperation["action"]];
}>();

const { t } = useI18n({ useScope: "global" });
const settingsT = useAssistantSettingsMessages();

function modelActions(model: ModelVO) {
  const disabled = props.disabled || !!props.busyModel;
  const operation = (action: ModelOperation["action"], label: string) => ({
    label,
    inline: true,
    disabled,
    danger: action === "delete",
    loading: props.busyModel?.model === model.id && props.busyModel.action === action,
    run: () => emit("change", model, action),
  });

  const actions = [];
  if (model.enabled && !model.chat_capable) {
    actions.push(operation("allowChat", settingsT("allowChat")));
  }
  if (model.enabled && !model.is_default && props.providerEnabled !== false) {
    actions.push(operation("default", t("assistantSettings.makeDefault")));
  }
  actions.push(
    {
      label: settingsT("configureReasoning"),
      inline: true,
      disabled,
      run: () => emit("edit", model),
    },
    operation(
      "toggle",
      t(model.enabled ? "assistantSettings.disable" : "assistantSettings.enable"),
    ),
    operation("delete", t("common.delete")),
  );
  return actions;
}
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
          <span v-if="model.reasoning_efforts.length" class="text-xs text-[var(--ink-secondary)]">
            {{ t("assistantChat.reasoningEffort") }}：{{
              model.reasoning_efforts.map((effort) => settingsT(effort)).join(" / ")
            }}
          </span>
        </div>

        <ListRowActions :actions="modelActions(model)" />
      </li>
    </ul>
  </div>
</template>
