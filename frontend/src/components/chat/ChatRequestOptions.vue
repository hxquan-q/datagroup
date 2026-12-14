<script setup lang="ts">
import {
  Brain,
  Check,
  ChevronDown,
  Database,
  LoaderCircle,
  RefreshCw,
  SlidersHorizontal,
} from "@lucide/vue";
import { computed, nextTick, ref, useTemplateRef, watch } from "vue";
import { useI18n } from "vue-i18n";
import type { AssistantCapabilities, AssistantReasoningEffort } from "~/api/assistantChat";
import { Button } from "~/components/ui/button";
import {
  Command,
  CommandEmpty,
  CommandGroup,
  CommandInput,
  CommandItem,
  CommandList,
} from "~/components/ui/command";
import { Popover, PopoverContent, PopoverTrigger } from "~/components/ui/popover";

const props = defineProps<{
  models: AssistantCapabilities["models"];
  effectiveModel?: AssistantCapabilities["models"][number];
  services: { id: string; name: string }[];
  mcpEnabled: boolean;
  loadingServices: boolean;
  failedServices: boolean;
  failedCapabilities: boolean;
  reloading: boolean;
  disabled: boolean;
}>();
const modelId = defineModel<string>("modelId");
const serviceId = defineModel<string>("serviceId");
const reasoningEffort = defineModel<AssistantReasoningEffort>("reasoningEffort");
const emit = defineEmits<{ reload: [] }>();
const { t } = useI18n();

type Field = "model" | "reasoningEffort" | "service";
const field = ref<Field>();

const hasError = computed(
  () => props.failedCapabilities || (props.mcpEnabled && props.failedServices),
);
const retryText = computed(() => {
  if (props.reloading) return t("common.loading");
  const error = t(props.failedCapabilities ? "common.loadFailed" : "assistantChat.serviceFailed");
  return `${error} · ${t("common.refresh")}`;
});
const retry = useTemplateRef<InstanceType<typeof Button>>("retry");
watch(hasError, async (failed) => {
  const button = retry.value?.$el;
  if (failed || document.activeElement !== button) return;
  const bar: HTMLElement = button.parentElement;
  await nextTick();
  if (document.activeElement === document.body)
    bar.querySelector<HTMLButtonElement>("button:enabled")?.focus();
});
const selectedService = computed(() => props.services.find((item) => item.id === serviceId.value));
const icons = { service: Database, model: SlidersHorizontal, reasoningEffort: Brain };
const fields = computed(() => {
  const rows: { field: Field; value: string; disabled?: boolean }[] = [];
  if (props.models.length)
    rows.push({
      field: "model",
      value: props.effectiveModel?.name || t("assistantChat.defaultModel"),
    });
  if (props.effectiveModel?.reasoning_efforts.length) {
    const effort = reasoningEffort.value ?? props.effectiveModel.default_reasoning_effort;
    rows.push({
      field: "reasoningEffort",
      value: effort ? t(`assistantChat.effort.${effort}`) : t("assistantChat.defaultModel"),
    });
  }
  if (props.mcpEnabled && (!props.failedServices || selectedService.value))
    rows.unshift({
      field: "service",
      value: props.loadingServices
        ? t("common.loading")
        : (selectedService.value?.name ??
          t(props.services.length ? "assistantChat.chooseService" : "assistantChat.noServices")),
      disabled: props.loadingServices || !props.services.length,
    });
  return rows;
});
type Choice = { id: string; label: string; detail?: string; selected: boolean };
const choices = computed<Choice[]>(() => {
  if (field.value === "model")
    return [
      { id: "", label: t("assistantChat.defaultModel"), selected: !modelId.value },
      ...props.models.map((item) => ({
        id: item.id,
        label: item.name,
        detail: item.provider_name,
        selected: item.id === modelId.value,
      })),
    ];
  if (field.value === "reasoningEffort")
    return [
      { id: "", label: t("assistantChat.defaultModel"), selected: !reasoningEffort.value },
      ...(props.effectiveModel?.reasoning_efforts ?? []).map((id) => ({
        id,
        label: t(`assistantChat.effort.${id}`),
        selected: id === reasoningEffort.value,
      })),
    ];
  return [
    { id: "", label: t("assistantChat.noServiceSelected"), selected: !serviceId.value },
    ...(props.failedServices ? [] : props.services).map((item) => ({
      id: item.id,
      label: item.name,
      selected: item.id === serviceId.value,
    })),
  ];
});
const choiceValue = (id?: string) => (id ? `id:${id}` : "default");
const selectedChoice = computed(() =>
  choiceValue(choices.value.find((choice) => choice.selected)?.id),
);
watch(
  () => props.disabled,
  (disabled) => {
    if (disabled) field.value = undefined;
  },
);

function toggle(option: Field, open: boolean) {
  if (open) field.value = option;
  else if (field.value === option) field.value = undefined;
}

function choose(id: string) {
  if (field.value === "model") modelId.value = id || undefined;
  else if (field.value === "service") serviceId.value = id || undefined;
  else
    reasoningEffort.value = props.effectiveModel?.reasoning_efforts.find((effort) => effort === id);
  field.value = undefined;
}
</script>

<template>
  <Button
    v-if="hasError"
    ref="retry"
    type="button"
    variant="outline"
    size="sm"
    class="option-trigger retry-trigger"
    :disabled="disabled"
    :aria-disabled="reloading || disabled"
    :aria-busy="reloading"
    :aria-label="retryText"
    :title="retryText"
    @click="!reloading && emit('reload')"
  >
    <LoaderCircle v-if="reloading" class="animate-spin" aria-hidden="true" />
    <RefreshCw v-else :stroke-width="1.75" aria-hidden="true" />
    <span class="option-text truncate">{{ retryText }}</span>
  </Button>
  <Popover
    v-for="item in fields"
    :key="item.field"
    :open="field === item.field"
    @update:open="toggle(item.field, $event)"
  >
    <PopoverTrigger as-child>
      <Button
        type="button"
        :variant="item.field === 'service' ? 'outline' : 'ghost'"
        size="sm"
        class="option-trigger"
        :class="{ 'is-selected': item.field === 'service' && selectedService }"
        :data-field="item.field"
        :disabled="disabled || item.disabled"
        :aria-label="t(`assistantChat.${item.field}`) + ' · ' + item.value"
        :title="t(`assistantChat.${item.field}`) + ' · ' + item.value"
      >
        <component :is="icons[item.field]" :stroke-width="1.75" aria-hidden="true" />
        <span class="option-text truncate">{{ item.value }}</span>
        <ChevronDown class="option-chevron" :stroke-width="1.75" aria-hidden="true" />
      </Button>
    </PopoverTrigger>
    <PopoverContent
      side="top"
      align="start"
      :collision-padding="12"
      class="w-80 max-w-[calc(100vw-1.5rem)] max-h-[var(--reka-popover-content-available-height)] overflow-auto p-2"
      :aria-label="t(`assistantChat.${item.field}`)"
    >
      <h3 class="px-2 pt-1 pb-2 text-sm font-semibold">
        {{ t(`assistantChat.${item.field}`) }}
      </h3>
      <Command :model-value="selectedChoice" :aria-label="t(`assistantChat.${item.field}`)">
        <CommandInput
          v-if="item.field !== 'reasoningEffort'"
          :aria-label="t('assistantChat.filterOptions')"
          :placeholder="t('assistantChat.filterOptions')"
        />
        <CommandList class="max-h-48 overflow-y-auto">
          <CommandEmpty>{{ t("assistantChat.noCommandMatches") }}</CommandEmpty>
          <CommandGroup>
            <CommandItem
              v-for="choice in choices"
              :key="choice.id"
              :value="choiceValue(choice.id)"
              class="min-h-10 min-w-0 md:min-h-9"
              @select="choose(choice.id)"
            >
              <span class="min-w-0 flex-1 truncate" :title="choice.label">{{ choice.label }}</span>
              <span
                v-if="choice.detail"
                class="max-w-[36%] truncate text-xs text-muted-foreground"
                >{{ choice.detail }}</span
              >
              <Check v-if="choice.selected" aria-hidden="true" />
            </CommandItem>
          </CommandGroup>
        </CommandList>
      </Command>
    </PopoverContent>
  </Popover>
</template>

<style scoped>
.option-trigger {
  min-width: 0;
  max-width: 15rem;
  height: 32px;
  padding-inline: 10px;
  flex-shrink: 1;
}
.option-trigger.is-selected {
  border-color: var(--selection-border);
  background: var(--brand-soft);
  color: var(--brand-link);
}
.option-trigger .option-chevron {
  width: 14px;
  height: 14px;
}
@container (width < 540px) {
  .option-trigger:not([data-field="service"]):not(:only-child) {
    padding-inline: 6px;
  }
  .retry-trigger,
  .option-trigger[data-field="model"],
  .option-trigger[data-field="reasoningEffort"] {
    min-width: 40px;
  }
  .option-trigger:not([data-field="service"]) .option-text,
  .option-chevron {
    display: none;
  }
}
@media (width < 768px) {
  .option-trigger {
    min-height: 40px;
  }
}
</style>
