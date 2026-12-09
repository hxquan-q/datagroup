<script setup lang="ts">
import Empty from "~/components/ui/empty/Empty.vue";
import EmptyDescription from "~/components/ui/empty/EmptyDescription.vue";
import EmptyHeader from "~/components/ui/empty/EmptyHeader.vue";

/**
 * Card tracks follow their collection's available width, including when a dock
 * narrows it. A short card keeps its own height; the empty state is not a card row.
 */
defineProps<{
  /** Number of cards; an empty collection renders `empty` in the grid's place. */
  count: number;
  /** Empty-state line shown when the collection has no cards. */
  empty?: string;
}>();
</script>

<template>
  <div class="resource-collection">
    <Empty v-if="count === 0">
      <EmptyHeader>
        <EmptyDescription>{{ empty }}</EmptyDescription>
      </EmptyHeader>
    </Empty>
    <div v-else class="resource-card-grid">
      <slot />
    </div>
  </div>
</template>

<style scoped>
.resource-collection {
  min-inline-size: 0;
  container: resource-cards / inline-size;
}

.resource-card-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  align-items: start;
  gap: var(--workspace-block-space);
}

@container resource-cards (width < 64rem) {
  .resource-card-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@container resource-cards (width < 40rem) {
  .resource-card-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
