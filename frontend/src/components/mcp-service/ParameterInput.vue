<script lang="ts">
export type ParameterValue = string | number | boolean | Date | unknown[] | null | undefined;
</script>

<script setup lang="ts">
import { computed } from "vue";
import { Input } from "~/components/ui/input";
import { TagsInput } from "~/components/ui/tags-input";
import { Switch } from "~/components/ui/switch";

const props = withDefaults(
  defineProps<{
    parameter: { name?: string; type?: string; description?: string };
    modelValue: unknown;
    placeholder?: string;
    teleported?: boolean;
  }>(),
  { placeholder: undefined, teleported: true },
);

const emit = defineEmits<{ (e: "update:modelValue", v: ParameterValue): void }>();

const inputValue = computed(() => {
  const value = props.modelValue;
  return typeof value === "string" || typeof value === "number" ? value : undefined;
});

// SQL parameters carry the literal value, including digits beyond Number.MAX_SAFE_INTEGER.
function updateNumber(event: Event) {
  const value = (event.target as HTMLInputElement).value;
  emit("update:modelValue", value === "" ? undefined : value);
}
</script>

<template>
  <Input
    v-if="parameter.type === 'String'"
    :model-value="inputValue"
    :placeholder="placeholder"
    class="w-full"
    @update:model-value="$emit('update:modelValue', $event)"
  />
  <Input
    v-else-if="parameter.type === 'Number'"
    type="number"
    :model-value="inputValue"
    class="w-full"
    @input="updateNumber"
  />
  <Switch
    v-else-if="parameter.type === 'Boolean'"
    :aria-label="parameter.name"
    :model-value="modelValue === true || modelValue === 'true'"
    @update:model-value="$emit('update:modelValue', $event)"
  />
  <el-date-picker
    v-else-if="parameter.type === 'DateTime'"
    :model-value="modelValue instanceof Date ? modelValue : inputValue"
    type="datetime"
    :teleported="teleported"
    class="w-full"
    @update:model-value="$emit('update:modelValue', $event)"
  />
  <TagsInput
    v-else-if="parameter.type === 'Array'"
    :model-value="Array.isArray(modelValue) ? modelValue : undefined"
    :placeholder="$t('mcpService.toolTest.tagPlaceholder')"
    class="w-full"
    @update:model-value="$emit('update:modelValue', $event)"
  />
  <Input
    v-else
    :model-value="inputValue"
    :placeholder="placeholder"
    class="w-full"
    @update:model-value="$emit('update:modelValue', $event)"
  />
</template>
