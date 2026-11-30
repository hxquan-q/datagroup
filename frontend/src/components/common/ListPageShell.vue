<script setup lang="ts">
interface Props {
  title?: string;
  description?: string;
}

defineProps<Props>();
</script>

<template>
  <div class="list-page table-page">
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
