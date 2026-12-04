<script setup lang="ts">
import type { DialogContentEmits, DialogContentProps } from "reka-ui"
import type { HTMLAttributes } from "vue"
import type { SheetVariants } from "."
import { reactiveOmit } from "@vueuse/core"
import { X } from "@lucide/vue"
import {
  DialogClose,
  DialogContent,
  DialogOverlay,
  DialogPortal,
  injectDialogRootContext,
  useForwardPropsEmits,
} from "reka-ui"
import { useI18n } from "vue-i18n"
import { keepOpenOnToast, useOverlayZIndex } from "~/lib/overlay"
import { cn } from "~/lib/utils"
import { sheetVariants } from "."

defineOptions({
  inheritAttrs: false,
})

const props = defineProps<DialogContentProps & {
  class?: HTMLAttributes["class"]
  side?: SheetVariants["side"]
}>()
const emits = defineEmits<DialogContentEmits>()

const delegatedProps = reactiveOmit(props, "class", "side")

const forwarded = useForwardPropsEmits(delegatedProps, emits)

const zIndex = useOverlayZIndex(injectDialogRootContext().open)
const { t } = useI18n()
</script>

<template>
  <DialogPortal>
    <DialogOverlay :style="{ zIndex }" class="fixed inset-0 bg-black/40" />
    <DialogContent
      data-slot="sheet-content"
      v-bind="{ ...forwarded, ...$attrs }"
      :style="{ zIndex }"
      :class="cn(sheetVariants({ side }), props.class)"
      @interact-outside="keepOpenOnToast"
    >
      <slot />

      <DialogClose
        class="absolute top-5 right-5 inline-flex size-7 items-center justify-center rounded-full text-text-secondary transition-colors hover:bg-accent hover:text-foreground focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-ring"
      >
        <X class="size-4" />
        <span class="sr-only">{{ t("common.close") }}</span>
      </DialogClose>
    </DialogContent>
  </DialogPortal>
</template>
