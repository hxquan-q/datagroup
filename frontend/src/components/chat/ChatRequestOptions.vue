<script setup lang="ts">
import { ArrowLeft, Check, ChevronRight, SlidersHorizontal } from "@lucide/vue";
import { computed, nextTick, ref, useId, watch } from "vue";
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
  disabled: boolean;
}>();
const modelId = defineModel<string>("modelId");
const serviceId = defineModel<string>("serviceId");
const reasoningEffort = defineModel<AssistantReasoningEffort>("reasoningEffort");
const emit = defineEmits<{ reload: [] }>();
const { t } = useI18n();
const titleId = useId();
const open = ref(false);
type Field = "model" | "reasoningEffort" | "service";
const field = ref<Field>();
const fieldButtons = ref<HTMLElement>();
const hasError = computed(
  () => props.failedCapabilities || (props.mcpEnabled && props.failedServices),
);
const selectedService = computed(() => props.services.find((item) => item.id === serviceId.value));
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
  if (props.mcpEnabled)
    rows.push({
      field: "service",
      value: props.loadingServices
        ? t("common.loading")
        : props.failedServices
          ? t("assistantChat.serviceFailed")
          : (selectedService.value?.name ??
            t(
              props.services.length
                ? "assistantChat.noServiceSelected"
                : "assistantChat.noServices",
            )),
      disabled: props.loadingServices || props.failedServices || !props.services.length,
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
    ...props.services.map((item) => ({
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
watch(open, (value) => {
  if (!value) field.value = undefined;
});
watch(
  () => props.disabled,
  (value) => {
    if (value) open.value = false;
  },
);
async function back() {
  const lastField = field.value;
  field.value = undefined;
  await nextTick();
  fieldButtons.value?.querySelector<HTMLElement>(`[data-field="${lastField}"]`)?.focus();
}
function choose(id: string) {
  if (field.value === "model") modelId.value = id || undefined;
  else if (field.value === "service") serviceId.value = id || undefined;
  else
    reasoningEffort.value = props.effectiveModel?.reasoning_efforts.find((effort) => effort === id);
  void back();
}
</script>

<template>
  <Popover v-if="fields.length || hasError" v-model:open="open">
    <PopoverTrigger as-child>
      <Button
        type="button"
        variant="ghost"
        size="sm"
        class="min-h-9 min-w-0 max-w-full sm:min-h-0"
        :disabled="disabled"
        :aria-label="
          selectedService
            ? t('assistantChat.requestOptions') +
              ' · ' +
              t('assistantChat.selectedService', { name: selectedService.name })
            : t('assistantChat.requestOptions')
        "
      >
        <SlidersHorizontal aria-hidden="true" />
        <span class="truncate">{{
          selectedService
            ? t("assistantChat.selectedService", { name: selectedService.name })
            : effectiveModel?.name || t("assistantChat.requestOptions")
        }}</span>
      </Button>
    </PopoverTrigger>
    <PopoverContent
      side="top"
      align="start"
      :collision-padding="12"
      class="w-80 max-w-[calc(100vw-1.5rem)] max-h-[var(--reka-popover-content-available-height)] overflow-auto p-3"
      :aria-labelledby="titleId"
    >
      <div class="flex items-center gap-2 px-1 pb-2">
        <Button
          v-if="field"
          type="button"
          variant="ghost"
          size="icon"
          :aria-label="t('assistantChat.backToOptions')"
          @click="back"
          ><ArrowLeft
        /></Button>
        <h3 :id="titleId" class="text-sm font-semibold">
          {{ t(field ? `assistantChat.${field}` : "assistantChat.requestOptions") }}
        </h3>
      </div>
      <Command
        v-if="field"
        :key="field"
        :model-value="selectedChoice"
        :aria-label="t(`assistantChat.${field}`)"
      >
        <CommandInput
          :aria-label="t('assistantChat.filterOptions')"
          :placeholder="t('assistantChat.filterOptions')"
        />
        <CommandList class="max-h-48 overflow-y-auto">
          <CommandEmpty>{{ t("assistantChat.noCommandMatches") }}</CommandEmpty>
          <CommandGroup>
            <CommandItem
              v-for="item in choices"
              :key="item.id"
              :value="choiceValue(item.id)"
              class="min-h-9 min-w-0"
              @select="choose(item.id)"
            >
              <span class="min-w-0 flex-1 truncate" :title="item.label">{{ item.label }}</span>
              <span v-if="item.detail" class="max-w-[36%] truncate text-xs text-muted-foreground">{{
                item.detail
              }}</span>
              <Check v-if="item.selected" aria-hidden="true" />
            </CommandItem>
          </CommandGroup>
        </CommandList>
      </Command>
      <div v-else ref="fieldButtons" class="grid gap-1">
        <Button
          v-for="item in fields"
          :key="item.field"
          :data-field="item.field"
          type="button"
          variant="ghost"
          class="h-auto min-h-10 justify-start rounded-md px-2 text-left"
          :disabled="item.disabled"
          @click="field = item.field"
        >
          <span class="shrink-0">{{ t(`assistantChat.${item.field}`) }}</span>
          <span
            class="ml-auto min-w-0 truncate text-xs text-muted-foreground"
            :title="item.value"
            >{{ item.value }}</span><ChevronRight aria-hidden="true" />
        </Button>
        <div
          v-if="hasError"
          class="flex items-center justify-between gap-2 px-2 text-xs"
          role="status"
        >
          {{ t("common.loadFailed") }}
          <Button type="button" variant="link" size="sm" @click="emit('reload')">{{
            t("common.refresh")
          }}</Button>
        </div>
      </div>
    </PopoverContent>
  </Popover>
</template>
