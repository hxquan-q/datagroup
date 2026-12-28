<script setup lang="ts">
import { useFormItem } from "element-plus"
import type { TagsInputRootEmits, TagsInputRootProps } from "reka-ui"
import type { HTMLAttributes } from "vue"
import { reactiveOmit } from "@vueuse/core"
import { TagsInputRoot, useForwardPropsEmits } from "reka-ui"
import TagsInputInput from "./TagsInputInput.vue"
import TagsInputItem from "./TagsInputItem.vue"
import TagsInputItemText from "./TagsInputItemText.vue"
import TagsInputItemDelete from "./TagsInputItemDelete.vue"
import { cn } from "~/lib/utils"

const props = defineProps<TagsInputRootProps & { class?: HTMLAttributes["class"]; placeholder?: string; inputId?: string; inputLabel?: string }>()
const emits = defineEmits<TagsInputRootEmits>()

const delegatedProps = reactiveOmit(props, "class", "placeholder", "inputId", "inputLabel")

const { form } = useFormItem()
const forwarded = useForwardPropsEmits(delegatedProps, emits)
</script>

<template>
  <TagsInputRoot
    v-slot="slotProps"
    data-slot="tags-input"
    v-bind="forwarded" :disabled="form?.disabled || props.disabled"
    :class="cn(
      'flex min-h-8 w-full flex-wrap items-center gap-1.5 rounded-sm border border-input bg-background px-2 py-1 text-body text-foreground transition-[color,border-color,box-shadow] duration-200 hover:border-border-strong focus-within:border-primary focus-within:ring-3 focus-within:ring-primary/20 aria-invalid:border-destructive aria-invalid:ring-destructive/20 data-[disabled]:cursor-not-allowed data-[disabled]:bg-secondary data-[disabled]:opacity-60 md:min-h-7.5',
      props.class,
    )"
  >
    <slot v-bind="slotProps">
      <TagsInputItem v-for="item in slotProps.modelValue" :key="String(item)" :value="item">
        <TagsInputItemText />
        <TagsInputItemDelete :aria-label="$t('common.delete') + ' ' + item" />
      </TagsInputItem>
      <TagsInputInput :id="inputId" :aria-label="inputLabel" :placeholder="placeholder" />
    </slot>
  </TagsInputRoot>
</template>
