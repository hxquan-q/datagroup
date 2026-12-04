<script setup lang="ts">
import type { PopoverContentEmits, PopoverContentProps } from "reka-ui"
import type { HTMLAttributes } from "vue"
import { reactiveOmit } from "@vueuse/core"
import { injectPopoverRootContext, PopoverContent, PopoverPortal, useForwardPropsEmits } from "reka-ui"
import { useOverlayZIndex } from "~/lib/overlay"
import { cn } from "~/lib/utils"

defineOptions({
  inheritAttrs: false,
})

const props = withDefaults(
  defineProps<PopoverContentProps & { class?: HTMLAttributes["class"] }>(),
  {
    align: "center",
    sideOffset: 4,
  },
)
const emits = defineEmits<PopoverContentEmits>()

const delegatedProps = reactiveOmit(props, "class")

const forwarded = useForwardPropsEmits(delegatedProps, emits)

const zIndex = useOverlayZIndex(injectPopoverRootContext().open)
</script>

<template>
  <PopoverPortal>
    <PopoverContent
      data-slot="popover-content"
      v-bind="{ ...forwarded, ...$attrs }"
      :style="{ zIndex }"
      :class="cn('w-72 rounded-md border border-border bg-popover p-4 text-body text-popover-foreground shadow-(--shadow-overlay) outline-none', props.class)"
    >
      <slot />
    </PopoverContent>
  </PopoverPortal>
</template>
