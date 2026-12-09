<script setup lang="ts">
interface Props {
  title?: string;
  description?: string;
  /** A directory with a dedicated scrollable body and a footer in the available workspace. */
  fillAvailable?: boolean;
}

defineProps<Props>();
</script>

<template>
  <div class="list-page table-page" :data-catalog-page="fillAvailable ? '' : undefined">
    <slot name="heading">
      <header v-if="title" class="page-heading">
        <div>
          <h1>{{ title }}</h1>
          <p v-if="description">{{ description }}</p>
        </div>
        <div v-if="$slots.actions" class="heading-actions">
          <slot name="actions" />
        </div>
      </header>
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
