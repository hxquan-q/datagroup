<script setup lang="ts">
import type { TagsInputInputProps } from "reka-ui"
import type { HTMLAttributes } from "vue"
import { reactiveOmit } from "@vueuse/core"
import { TagsInputInput, useForwardProps } from "reka-ui"
import { useControlField } from "~/composables/useControlField"
import { cn } from "~/lib/utils"

const props = defineProps<TagsInputInputProps & { id?: string; class?: HTMLAttributes["class"] }>()

const delegatedProps = reactiveOmit(props, "class")

const forwardedProps = useForwardProps(delegatedProps)
const field = useControlField(props)
</script>

<template>
  <TagsInputInput
    data-slot="tags-input-input"
    v-bind="{ ...forwardedProps, ...field }"
    :class="cn('min-h-5 min-w-16 flex-1 bg-transparent px-1 text-body outline-none placeholder:text-text-muted disabled:cursor-not-allowed', props.class)"
  />
</template>
