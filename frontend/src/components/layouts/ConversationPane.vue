<script setup lang="ts">
defineProps<{ dockToolbar?: boolean }>();
</script>

<template>
  <section class="conversation-pane">
    <Teleport defer to="#workspace-title" :disabled="!dockToolbar">
      <div class="conversation-pane-header" :class="{ 'is-docked': dockToolbar }">
        <slot name="toolbar" />
      </div>
    </Teleport>
    <slot />
  </section>
</template>

<style scoped>
.conversation-pane {
  display: flex;
  min-inline-size: 0;
  min-block-size: 0;
  flex-direction: column;
}

.conversation-pane-header {
  display: flex;
  flex: none;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  padding: 8px 16px;
  border-block-end: 1px solid var(--stroke-default);
}

.conversation-pane-header.is-docked {
  flex: 1 1 0;
  min-width: 0;
  padding: 0;
  border: 0;
}
</style>
