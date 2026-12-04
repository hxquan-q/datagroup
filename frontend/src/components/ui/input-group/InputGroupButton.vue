<script setup lang="ts">
import type { InputGroupButtonProps } from "."
import { cn } from "~/lib/utils"
import { Button } from "~/components/ui/button"
import { inputGroupButtonVariants } from "."

const props = withDefaults(defineProps<InputGroupButtonProps>(), {
  size: "xs",
  variant: "ghost",
})
</script>

<template>
  <!-- size null: the group sizes come from inputGroupButtonVariants, not Button's md: heights. -->
  <Button
    :data-size="props.size"
    :variant="props.variant"
    :size="null"
    :class="cn(inputGroupButtonVariants({ size: props.size }), props.class)"
  >
    <slot />
  </Button>
</template>
