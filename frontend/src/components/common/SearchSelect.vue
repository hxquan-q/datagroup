<script setup lang="ts" generic="T extends string | string[]">
import {
  computed,
  nextTick,
  ref,
  shallowRef,
  useTemplateRef,
  watch,
  type HTMLAttributes,
} from "vue";
import { useI18n } from "vue-i18n";
import { useFormItem } from "element-plus";
import { Check, ChevronDown, LoaderCircle, X } from "@lucide/vue";
import {
  ComboboxAnchor,
  ComboboxContent,
  ComboboxGroup,
  ComboboxInput,
  ComboboxItem,
  ComboboxItemIndicator,
  ComboboxLabel,
  ComboboxPortal,
  ComboboxRoot,
  ComboboxTrigger,
  ComboboxViewport,
  useFilter,
} from "reka-ui";
import { Button } from "~/components/ui/button";
import { TagsInput, TagsInputItem, TagsInputItemDelete } from "~/components/ui/tags-input";
import { useControlField } from "~/composables/useControlField";
import { useOverlayZIndex } from "~/lib/overlay";
import { cn } from "~/lib/utils";

interface Option {
  value: string;
  label: string;
  description?: string;
  group?: string;
  disabled?: boolean;
}

defineOptions({ inheritAttrs: false });
const props = defineProps<{
  id?: string;
  class?: HTMLAttributes["class"];
  modelValue?: T | null;
  options: readonly (Option | string)[];
  multiple?: boolean;
  inline?: boolean;
  remote?: boolean;
  clearable?: boolean;
  allowCreate?: boolean;
  loading?: boolean;
  disabled?: boolean;
  placeholder?: string;
  emptyText?: string;
  error?: string;
  /** Independent sources keep their valid options during loading and recovery. */
  partialResults?: boolean;
}>();
const emit = defineEmits<{
  "update:modelValue": [value: T];
  "update:open": [open: boolean];
  change: [value: T];
  search: [query: string];
  retry: [];
}>();

const { t } = useI18n();
const { form, formItem } = useFormItem();
const field = useControlField(props);
const disabled = computed(() => form?.disabled || props.disabled);
const open = ref(false);
const zIndex = useOverlayZIndex(open);
const root = useTemplateRef<{ highlightFirstItem: () => void }>("root");
const input = useTemplateRef<InstanceType<typeof ComboboxInput>>("input");
const query = ref("");
const { contains } = useFilter({ sensitivity: "base" });
const options = computed(() =>
  props.options.map((item): Option =>
    typeof item === "string" ? { value: item, label: item } : item,
  ),
);
const values = computed<string[]>(() =>
  Array.isArray(props.modelValue) ? props.modelValue : props.modelValue ? [props.modelValue] : [],
);
// Read each result page even before the first selection, while its labels are available.
const labels = shallowRef(new Map<string, string>());
watch(
  [options, values],
  ([items, selected]) => {
    const next = new Map(items.map((item) => [item.value, item.label]));
    if (props.remote) {
      for (const key of selected) {
        const label = labels.value.get(key);
        if (label && !next.has(key)) next.set(key, label);
      }
    }
    labels.value = next;
  },
  { immediate: true },
);
const selectedLabel = computed(() => labels.value.get(values.value[0]) ?? values.value[0] ?? "");
const groups = computed(() => {
  const term = query.value.trim();
  const items = options.value.filter(
    (item) =>
      props.remote || !term || contains(item.label, term) || contains(item.description ?? "", term),
  );
  if (
    props.allowCreate &&
    term &&
    !labels.value.has(term) &&
    !items.some((item) => item.label === term)
  ) {
    items.unshift({ value: term, label: term });
  }
  const grouped = new Map<string, Option[]>();
  for (const item of items) {
    const key = item.group ?? "";
    const list = grouped.get(key);
    if (list) list.push(item);
    else grouped.set(key, [item]);
  }
  return grouped;
});

watch(open, (value) => {
  if (!value) {
    if (props.remote && query.value) emit("search", "");
    query.value = "";
  }
  emit("update:open", value);
});
watch(disabled, (value) => {
  if (value) open.value = false;
});

function search(event: Event) {
  const text = (event.target as HTMLInputElement).value;
  query.value = text;
  if ((event as InputEvent).isComposing) return;
  emit("search", text);
  if (props.allowCreate && text) void nextTick(() => root.value?.highlightFirstItem());
}

function commit(value: unknown) {
  if (disabled.value) return;
  query.value = "";
  if (value !== props.modelValue) {
    emit("update:modelValue", value as T);
    emit("change", value as T);
    if (formItem?.prop) void nextTick(() => formItem.validate("change", () => {}));
  }
  if (props.remote) emit("search", "");
}

function clear() {
  commit(props.multiple ? [] : "");
  void nextTick(() => input.value?.$el.focus());
}

const hasOptions = computed(
  () => groups.value.size > 0 && (props.partialResults || (!props.loading && !props.error)),
);

function onKey(event: KeyboardEvent) {
  if (event.isComposing || event.keyCode === 229) return;
  if (event.key === "Enter" && open.value && !hasOptions.value) {
    event.preventDefault();
    event.stopPropagation();
    if (!props.loading && props.error) emit("retry");
  }
}
</script>

<template>
  <ComboboxRoot
    ref="root"
    v-model:open="open"
    :model-value="modelValue"
    :multiple="multiple"
    :disabled="disabled"
    :reset-search-term-on-blur="false"
    :reset-search-term-on-select="false"
    ignore-filter
    open-on-click
    :class="cn('min-w-0 w-full', props.class)"
    @update:model-value="commit"
  >
    <ComboboxAnchor
      class="flex min-h-11 w-full min-w-0 flex-wrap items-center gap-1 rounded-control border border-input bg-background px-2 text-body text-foreground transition-colors hover:border-border-strong focus-within:border-primary focus-within:ring-2 focus-within:ring-primary/20 has-[input[aria-invalid=true]]:border-destructive md:min-h-7.5"
      :class="disabled && 'cursor-not-allowed bg-secondary opacity-60'"
    >
      <TagsInput
        v-if="multiple && values.length"
        :model-value="values"
        :disabled="disabled"
        class="contents"
        @update:model-value="commit"
      >
        <TagsInputItem
          v-for="value in values"
          :key="value"
          :value="value"
          class="max-w-full min-w-0 my-0.5"
        >
          <span class="truncate px-2" :title="labels.get(value) ?? value">{{
            labels.get(value) ?? value
          }}</span>
          <TagsInputItemDelete
            :aria-label="t('common.delete') + ' ' + (labels.get(value) ?? value)"
          />
        </TagsInputItem>
      </TagsInput>
      <div class="relative min-w-12 flex-1">
        <span
          v-if="!multiple && !query && selectedLabel"
          data-selected-label
          class="pointer-events-none absolute inset-0 truncate"
          :title="selectedLabel"
          >{{ selectedLabel }}</span
        >
        <ComboboxInput
          ref="input"
          v-bind="{ ...$attrs, ...field }"
          :model-value="query"
          :placeholder="values.length ? '' : placeholder || t('common.selectOption')"
          :title="!multiple && selectedLabel ? selectedLabel : undefined"
          :aria-busy="loading"
          class="block w-full min-w-0 bg-transparent outline-none placeholder:text-text-muted disabled:cursor-not-allowed"
          @input="search"
          @compositionend="search"
          @keydown.capture="onKey"
        />
      </div>
      <Button
        v-if="clearable && values.length && !disabled"
        type="button"
        variant="ghost"
        size="icon"
        class="size-6"
        :aria-label="t('common.clear')"
        @click="clear"
      >
        <X :size="14" aria-hidden="true" />
      </Button>
      <ComboboxTrigger
        type="button"
        tabindex="-1"
        class="flex size-6 shrink-0 items-center justify-center text-text-muted"
        :aria-label="t('common.selectOption')"
      >
        <LoaderCircle v-if="loading" :size="16" class="animate-spin" aria-hidden="true" />
        <ChevronDown v-else :size="16" aria-hidden="true" />
      </ComboboxTrigger>
    </ComboboxAnchor>
    <ComboboxPortal :disabled="inline">
      <ComboboxContent
        :position="inline ? 'inline' : 'popper'"
        :side-offset="4"
        :collision-padding="8"
        :style="{ zIndex }"
        class="overflow-hidden rounded-control border border-border bg-popover text-popover-foreground"
        :class="
          inline
            ? 'mt-1 w-full'
            : 'w-(--reka-combobox-trigger-width) max-w-[calc(100vw-16px)] shadow-(--shadow-overlay)'
        "
      >
        <ComboboxViewport
          class="overflow-y-auto p-1"
          :class="
            inline
              ? 'max-h-[min(14rem,35dvh)]'
              : 'max-h-[min(18rem,var(--reka-combobox-content-available-height))]'
          "
        >
          <div
            v-if="loading || error || !groups.size"
            class="px-2 py-3 text-center text-sm text-text-muted"
          >
            <span v-if="loading" role="status">{{ t("common.loading") }}</span>
            <div
              v-else-if="error"
              class="flex flex-wrap items-center justify-center gap-2"
              role="status"
            >
              {{ error }}
              <Button
                type="button"
                size="sm"
                variant="outline"
                :disabled="disabled"
                @mousedown.prevent
                @click.stop="emit('retry')"
                >{{ t("common.refresh") }}</Button
              >
            </div>
            <span v-else role="status">{{ emptyText || t("common.noSearchResults") }}</span>
          </div>
          <template v-if="hasOptions">
            <ComboboxGroup v-for="[label, items] in groups" :key="label">
              <ComboboxLabel v-if="label" class="px-2 py-1 text-xs font-medium text-text-muted">{{
                label
              }}</ComboboxLabel>
              <ComboboxItem
                v-for="item in items"
                :key="item.value"
                :value="item.value"
                :title="item.label"
                :text-value="item.label"
                :disabled="item.disabled"
                class="flex min-h-11 cursor-default items-center gap-2 rounded-sm px-2 py-1 text-body outline-none data-[highlighted]:bg-accent data-[disabled]:opacity-50 md:min-h-8"
              >
                <span class="min-w-0 flex-1 truncate" :title="item.label">{{ item.label }}</span>
                <span
                  v-if="item.description"
                  class="max-w-[50%] truncate text-xs text-text-muted"
                  :title="item.description"
                  >{{ item.description }}</span
                >
                <ComboboxItemIndicator
                  ><Check :size="16" aria-hidden="true"
                /></ComboboxItemIndicator>
              </ComboboxItem>
            </ComboboxGroup>
          </template>
        </ComboboxViewport>
      </ComboboxContent>
    </ComboboxPortal>
  </ComboboxRoot>
</template>
