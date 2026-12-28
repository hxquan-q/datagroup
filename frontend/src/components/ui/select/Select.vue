<script setup lang="ts">
import { useFormItem } from "element-plus"
import type { SelectRootEmits, SelectRootProps } from "reka-ui"
import { SelectRoot, useForwardPropsEmits } from "reka-ui"

const props = defineProps<SelectRootProps>()
const emits = defineEmits<SelectRootEmits>()

const { form } = useFormItem()
const forwarded = useForwardPropsEmits(props, emits)
</script>

<template>
  <SelectRoot v-bind="forwarded" :disabled="form?.disabled || props.disabled">
    <slot />
  </SelectRoot>
</template>
