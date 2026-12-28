<template>
  <div class="console-toolbar">
    <div class="console-toolbar-controls">
      <slot />
    </div>
    <div v-if="$slots.actions" class="console-toolbar-actions">
      <slot name="actions" />
    </div>
  </div>
</template>

<style scoped>
.console-toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 12px;
}

.console-toolbar-controls {
  flex: 1 1 240px;
  min-width: 0;
}

.console-toolbar-actions {
  display: flex;
  max-width: 100%;
  align-items: center;
  gap: 8px;
  margin-inline-start: auto;
}
</style>
