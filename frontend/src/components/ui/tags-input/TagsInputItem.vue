<script setup lang="ts">
import type { TagsInputItemProps } from "reka-ui"
import type { HTMLAttributes } from "vue"
import { reactiveOmit } from "@vueuse/core"
import { TagsInputItem, useForwardProps } from "reka-ui"
import { cn } from "~/lib/utils"

const props = defineProps<TagsInputItemProps & { class?: HTMLAttributes["class"] }>()

const delegatedProps = reactiveOmit(props, "class")

const forwardedProps = useForwardProps(delegatedProps)
</script>

<template>
  <TagsInputItem
    data-slot="tags-input-item"
    v-bind="forwardedProps"
    :class="cn('flex h-5.5 items-center rounded-full border border-border bg-secondary text-xs font-medium text-secondary-foreground data-[state=active]:border-primary data-[state=active]:ring-2 data-[state=active]:ring-primary/20', props.class)"
  >
    <slot />
  </TagsInputItem>
</template>
