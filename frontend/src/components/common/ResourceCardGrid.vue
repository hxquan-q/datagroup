<script setup lang="ts">
/**
 * The column rhythm of every collection card view: three across, two on narrower
 * screens, one on phones. The empty state replaces the grid instead of sitting in it.
 */
defineProps<{
  /** Number of cards; an empty collection renders `empty` in the grid's place. */
  count: number;
  /** Empty-state line shown when the collection has no cards. */
  empty?: string;
}>();
</script>

<template>
  <div v-if="count === 0" class="resource-card-empty">
    <el-empty :description="empty" />
  </div>
  <div v-else class="resource-card-grid">
    <slot />
  </div>
</template>

<style scoped>
.resource-card-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 24px;
}

.resource-card-empty {
  padding: 40px 0;
}

@media (width < 1100px) {
  .resource-card-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (width < 768px) {
  .resource-card-grid {
    grid-template-columns: minmax(0, 1fr);
    gap: 16px;
  }
}
</style>
