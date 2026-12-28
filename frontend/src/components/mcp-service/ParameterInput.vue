<script setup lang="ts">
import { Input } from "~/components/ui/input";
import { TagsInput } from "~/components/ui/tags-input";
import { Switch } from "~/components/ui/switch";
withDefaults(
  defineProps<{
    parameter: { name?: string; type?: string; description?: string };
    modelValue: any;
    placeholder?: string;
    teleported?: boolean;
  }>(),
  { teleported: true },
);

const emit = defineEmits<{ (e: "update:modelValue", v: any): void }>();

// SQL parameters carry the literal value, including digits beyond Number.MAX_SAFE_INTEGER.
function updateNumber(event: Event) {
  const value = (event.target as HTMLInputElement).value;
  emit("update:modelValue", value === "" ? undefined : value);
}
</script>

<template>
  <Input
    v-if="parameter.type === 'String'"
    :model-value="modelValue"
    :placeholder="placeholder"
    class="w-full"
    @update:model-value="$emit('update:modelValue', $event)"
  />
  <Input
    v-else-if="parameter.type === 'Number'"
    type="number"
    :model-value="modelValue"
    class="w-full"
    @input="updateNumber"
  />
  <Switch
    v-else-if="parameter.type === 'Boolean'"
    :aria-label="parameter.name"
    :model-value="modelValue"
    @update:model-value="$emit('update:modelValue', $event)"
  />
  <el-date-picker
    v-else-if="parameter.type === 'DateTime'"
    :model-value="modelValue"
    type="datetime"
    :teleported="teleported"
    class="w-full"
    @update:model-value="$emit('update:modelValue', $event)"
  />
  <TagsInput
    v-else-if="parameter.type === 'Array'"
    :model-value="modelValue"
    :placeholder="$t('mcpService.toolTest.tagPlaceholder')"
    class="w-full"
    @update:model-value="$emit('update:modelValue', $event)"
  />
  <Input
    v-else
    :model-value="modelValue"
    :placeholder="placeholder"
    class="w-full"
    @update:model-value="$emit('update:modelValue', $event)"
  />
</template>
