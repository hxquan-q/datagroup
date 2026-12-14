<script setup lang="ts">
import { computed } from "vue";
import { useMediaQuery } from "@vueuse/core";

interface Props {
  title?: string;
  dockHeading?: boolean;
  /** A directory with a dedicated scrollable body and a footer in the available workspace. */
  fillAvailable?: boolean;
}

const props = defineProps<Props>();
const desktop = useMediaQuery("(width >= 960px)");
const docked = computed(() => props.dockHeading && desktop.value);
</script>

<template>
  <div class="list-page table-page" :data-catalog-page="fillAvailable ? '' : undefined">
    <slot name="heading">
      <Teleport v-if="title" defer to="#workspace-title" :disabled="!docked">
        <component :is="docked ? 'div' : 'header'" class="page-heading">
          <h1>{{ title }}</h1>
          <div v-if="$slots.actions" class="heading-actions">
            <slot name="actions" />
          </div>
        </component>
      </Teleport>
    </slot>
    <slot />
  </div>
</template>

<style scoped>
/* Leave short-height windows and phone layouts in the app's normal page flow. */
@media (width >= 768px) and (height >= 30rem) {
  .list-page[data-catalog-page] {
    block-size: 100%;
    min-block-size: 0;
  }

  .list-page[data-catalog-page] > .page-heading {
    flex: none;
  }
}
</style>
