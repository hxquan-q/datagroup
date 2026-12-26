<script setup lang="ts">
import type { CSSProperties } from "vue"
import type { ToasterProps } from "vue-sonner"
import { reactiveOmit } from "@vueuse/core"
import { CircleCheck, Info, LoaderCircle, OctagonX, TriangleAlert, X } from "@lucide/vue"
import { Toaster as Sonner } from "vue-sonner"
import { cn } from "~/lib/utils"
import "vue-sonner/style.css"

const props = defineProps<ToasterProps>()
const forwarded = reactiveOmit(props, "class")

// vue-sonner keeps its palette in CSS variables on the toaster element; point them at the design tokens.
const tokens = {
  "--normal-bg": "var(--popover)",
  "--normal-text": "var(--popover-foreground)",
  "--normal-border": "var(--border)",
  "--border-radius": "var(--radius-panel)",
  "--success-bg": "var(--ep-color-success-light-9)",
  "--success-border": "var(--ep-color-success-light-8)",
  "--success-text": "var(--status-success)",
  "--info-bg": "var(--brand-soft)",
  "--info-border": "var(--brand-light-8)",
  "--info-text": "var(--brand-link)",
  "--warning-bg": "var(--ep-color-warning-light-9)",
  "--warning-border": "var(--ep-color-warning-light-8)",
  "--warning-text": "var(--status-warning)",
  "--error-bg": "var(--ep-color-danger-light-9)",
  "--error-border": "var(--ep-color-danger-light-8)",
  "--error-text": "var(--status-danger)",
  "fontFamily": "var(--font-sans)",
  // A modal Reka dialog sets pointer-events: none on body; toasts stay clickable above it.
  "pointerEvents": "auto",
} as CSSProperties

const toastStyle: CSSProperties = {
  fontSize: "var(--font-size-body)",
  boxShadow: "var(--shadow-overlay)",
}
</script>

<template>
  <!-- Reka dialogs and sheets treat a pointerdown (on touch, the click after it) that bubbles to
       document as an outside press. Stopping both here keeps a press on a toast, such as its close
       button, from dismissing a modal underneath, including raw reka-ui ones outside components/ui. -->
  <div class="contents" @pointerdown.stop @click.stop>
    <Sonner
      v-bind="forwarded"
      :class="cn('toaster group', props.class)"
      :style="{ ...tokens, ...(props.style as CSSProperties) }"
      :close-button-position="props.closeButtonPosition ?? 'top-right'"
      :toast-options="{ ...props.toastOptions, style: { ...toastStyle, ...props.toastOptions?.style } }"
    >
      <template #success-icon>
        <CircleCheck class="size-4" />
      </template>
      <template #info-icon>
        <Info class="size-4" />
      </template>
      <template #warning-icon>
        <TriangleAlert class="size-4" />
      </template>
      <template #error-icon>
        <OctagonX class="size-4" />
      </template>
      <template #loading-icon>
        <div>
          <LoaderCircle class="size-4 animate-spin" />
        </div>
      </template>
      <template #close-icon>
        <X class="size-3" />
      </template>
    </Sonner>
  </div>
</template>

<style>
@media (max-width: 600px) {
  [data-sonner-toaster].toast-clear-dialog {
    width: auto;
  }

  [data-sonner-toaster].toast-clear-dialog [data-sonner-toast] {
    width: 100%;
  }
}
</style>
