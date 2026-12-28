<script setup lang="ts">
import { useFormItem } from "element-plus"
import type { NumberFieldRootEmits, NumberFieldRootProps } from "reka-ui"
import type { HTMLAttributes } from "vue"
import { reactiveOmit } from "@vueuse/core"
import { NumberFieldRoot, useForwardPropsEmits } from "reka-ui"
import NumberFieldContent from "./NumberFieldContent.vue"
import NumberFieldInput from "./NumberFieldInput.vue"
import NumberFieldIncrement from "./NumberFieldIncrement.vue"
import NumberFieldDecrement from "./NumberFieldDecrement.vue"
import { cn } from "~/lib/utils"

const props = defineProps<NumberFieldRootProps & { class?: HTMLAttributes["class"] }>()
const emits = defineEmits<NumberFieldRootEmits>()

const delegatedProps = reactiveOmit(props, "class")

const { form } = useFormItem()
const forwarded = useForwardPropsEmits(delegatedProps, emits)
</script>

<template>
  <NumberFieldRoot data-slot="number-field" v-bind="forwarded" :disabled="form?.disabled || props.disabled" :class="cn('grid gap-1.5', props.class)">
    <slot>
      <NumberFieldContent>
        <NumberFieldDecrement />
        <NumberFieldInput class="px-8" />
        <NumberFieldIncrement />
      </NumberFieldContent>
    </slot>
  </NumberFieldRoot>
</template>
