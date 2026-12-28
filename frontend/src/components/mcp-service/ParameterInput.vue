<script setup lang="ts">
withDefaults(
  defineProps<{
    parameter: { type?: string; description?: string };
    modelValue: any;
    size?: "small" | "default" | "large";
    placeholder?: string;
    teleported?: boolean;
  }>(),
  { teleported: true },
);

defineEmits<{ (e: "update:modelValue", v: any): void }>();
</script>

<template>
  <el-input
    v-if="parameter.type === 'String'"
    :model-value="modelValue"
    :size="size"
    :placeholder="placeholder"
    class="w-full"
    @update:model-value="$emit('update:modelValue', $event)"
  />
  <el-input
    v-else-if="parameter.type === 'Number'"
    type="number"
    :model-value="modelValue"
    :size="size"
    class="w-full"
    @update:model-value="$emit('update:modelValue', $event === '' ? undefined : $event)"
  >
    <template #suffix>
      <span class="text-xs font-mono font-semibold text-[var(--ep-text-color-placeholder)]">#</span>
    </template>
  </el-input>
  <el-switch
    v-else-if="parameter.type === 'Boolean'"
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
  <el-input-tag
    v-else-if="parameter.type === 'Array'"
    :model-value="modelValue"
    :size="size"
    :placeholder="$t('mcpService.toolTest.tagPlaceholder')"
    class="w-full"
    @update:model-value="$emit('update:modelValue', $event)"
  />
  <el-input
    v-else
    :model-value="modelValue"
    :size="size"
    :placeholder="placeholder"
    class="w-full"
    @update:model-value="$emit('update:modelValue', $event)"
  />
</template>
